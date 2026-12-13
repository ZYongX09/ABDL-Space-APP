package org.joinmastodon.android.api.session;

import android.os.Handler;
import android.os.Looper;

import org.joinmastodon.android.api.MastodonErrorResponse;
import org.joinmastodon.android.api.requests.nbw.NBWAppRequest;
import org.joinmastodon.android.model.NBWCapabilities;
import org.joinmastodon.android.model.NBWEndpoints;
import org.joinmastodon.android.model.NBWForumOptions;
import org.joinmastodon.android.model.NBWSelection;
import org.joinmastodon.android.ui.utils.UiUtils;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

import me.grishka.appkit.api.Callback;
import me.grishka.appkit.api.ErrorResponse;

/** Session-owned, account-scoped single flight. Opening an editor only observes this snapshot. */
public final class NBWForumOptionsRepository{
	public static final long TTL_MS=30*1000L;
	public static final long DISPLAY_GRACE_MS=120*1000L;
	public enum State{ LOADING, READY, STALE, UNAVAILABLE, LOCAL_ONLY }
	public interface Cancelable{ void cancel(); }
	public interface Result<T>{
		void success(T value);
		void failure(ErrorResponse error);
		default void failure(){ failure(null); }
	}
	public interface Transport{
		Cancelable capabilities(Result<NBWCapabilities> result);
		Cancelable options(Result<NBWForumOptions> result);
		Cancelable consent(boolean accepted, Result<Object> result);
	}
	public interface SelectionStore{ NBWSelection load(); void save(NBWSelection value); }
	public static final class Snapshot{
		public final State state;
		public final NBWCapabilities capabilities;
		public final NBWForumOptions options;
		public final NBWSelection selection;
		public final NBWEndpoints endpoints;
		public final boolean consentSaving, endpointsFresh, canDisplayRemote, explicitlyDisabled;
		/** generation fences display; read/write epochs also retire work across a temporary gap. */
		public final long generation, readEpoch, writeEpoch;
		private final boolean capabilityFresh;
		Snapshot(State state, NBWCapabilities capabilities, NBWForumOptions options, NBWSelection selection, boolean consentSaving, long generation,
				 NBWEndpoints endpoints, boolean endpointsFresh, boolean capabilityFresh, boolean canDisplayRemote, boolean explicitlyDisabled,
				 long readEpoch, long writeEpoch){
			this.state=state; this.capabilities=capabilities; this.options=options; this.selection=selection; this.consentSaving=consentSaving; this.generation=generation;
			this.endpoints=endpoints; this.endpointsFresh=endpointsFresh; this.capabilityFresh=capabilityFresh;
			this.canDisplayRemote=canDisplayRemote; this.explicitlyDisabled=explicitlyDisabled;
			this.readEpoch=readEpoch; this.writeEpoch=writeEpoch;
		}
		public boolean canRead(){ return !explicitlyDisabled && endpointsFresh && endpoints!=null && endpoints.canRead() && capabilityFresh && capabilities.canRead(); }
		public boolean canWrite(){ return canRead() && endpoints.canWrite() && capabilities.canWrite(); }
		public boolean hasFallbackConsent(){ return canWrite() && Boolean.TRUE.equals(capabilities.fallback.consented); }
		private Snapshot withoutAuthority(){
			return new Snapshot(state,capabilities,options,selection,consentSaving,generation,endpoints,false,false,canDisplayRemote,explicitlyDisabled,readEpoch,writeEpoch);
		}
	}

	private final Transport transport;
	private final LongSupplier clock;
	private final SelectionStore store;
	private final Runnable invalidateRemote;
	private final Consumer<Runnable> dispatch;
	private final NBWEndpointsRepository endpointRepository;
	private final Handler handler=new Handler(Looper.getMainLooper());
	private final Runnable permissionDeadline=()->{ synchronized(this){ publish(); } };
	private Cancelable endpointSubscription;
	private NBWEndpoints endpoints;
	private long endpointGeneration=-1, endpointLeaseEpoch=-1, capabilityDiscovery=-1;
	private final Set<Consumer<Snapshot>> observers=new HashSet<>();
	private final HashMap<Cancelable,Boolean> remoteRequests=new HashMap<>();
	private State state=State.UNAVAILABLE;
	private NBWCapabilities capabilities, unavailableCapabilities;
	private NBWForumOptions options;
	private NBWSelection selection;
	private Cancelable capabilityCall, optionsCall, consentCall;
	private boolean capabilityLoading, optionsLoading, consentSaving, active, capabilityUnavailable, explicitlyDisabled;
	private boolean readWasLive, writeWasLive;
	private long generation=1, readEpoch=1, writeEpoch=2, lastAttempt=-TTL_MS, lastOptions=-TTL_MS, lastConfirmedReadAt=-1;
	private long capabilityAttempt, optionsAttempt, consentAttempt;
	private NBWEndpointsRepository.Snapshot pendingDiscovery;
	private Consumer<Boolean> consentResult;

	public NBWForumOptionsRepository(Transport transport, LongSupplier clock, SelectionStore store, Runnable invalidateRemote, Consumer<Runnable> dispatch){
		this(transport,clock,store,invalidateRemote,dispatch,NBWEndpointsRepository.getInstance());
	}
	public NBWForumOptionsRepository(Transport transport, LongSupplier clock, SelectionStore store, Runnable invalidateRemote, Consumer<Runnable> dispatch, NBWEndpointsRepository endpointRepository){
		this.transport=transport; this.clock=clock; this.store=store; this.invalidateRemote=invalidateRemote; this.dispatch=dispatch; this.endpointRepository=endpointRepository;
		NBWSelection stored=store.load(); selection=stored==null ? NBWSelection.ai() : stored;
	}

	public static NBWForumOptionsRepository forSession(AccountSession session){
		return new NBWForumOptionsRepository(new Transport(){
			private <T> Cancelable send(NBWAppRequest<T> request, Result<T> result){
				request.bindNBWSession(session).setNBWCancellationCleanup(result::failure).setCallback(new Callback<>(){
					@Override public void onSuccess(T value){ result.success(value); }
					@Override public void onError(ErrorResponse error){ result.failure(error); }
				}).exec(session.getID());
				return request::cancel;
			}
			public Cancelable capabilities(Result<NBWCapabilities> r){ return send(NBWAppRequest.capabilities(), r); }
			public Cancelable options(Result<NBWForumOptions> r){ return send(NBWAppRequest.options(), r); }
			public Cancelable consent(boolean accepted, Result<Object> r){ return send(NBWAppRequest.fallbackConsent(accepted), r); }
		}, android.os.SystemClock::elapsedRealtime, new SelectionStore(){
			public NBWSelection load(){
				var prefs=session.getRawLocalPreferences();
				int fid=prefs.getInt("nbw_v2_manual_fid", 0), typeid=prefs.getInt("nbw_v2_manual_typeid", 0);
				return "manual".equals(prefs.getString("nbw_v2_classification", "ai")) && fid>0 ? NBWSelection.manual(fid, typeid) : NBWSelection.ai();
			}
			public void save(NBWSelection value){
				session.getRawLocalPreferences().edit().putString("nbw_v2_classification", value.mode)
						.putInt("nbw_v2_manual_fid", value.fid==null ? 0 : value.fid).putInt("nbw_v2_manual_typeid", value.typeid==null ? 0 : value.typeid).apply();
			}
		}, ()->session.getCacheController().clearNBWRemoteCache(), UiUtils::runOnUiThread);
	}

	public synchronized Snapshot getSnapshot(){ return snapshot(endpointRepository.getSnapshot()); }

	private Snapshot snapshot(NBWEndpointsRepository.Snapshot routing){
		boolean current=active && routing.generation==endpointGeneration && Objects.equals(endpoints,routing.endpoints);
		long age=clock.getAsLong()-lastConfirmedReadAt;
		boolean confirmed=current && !explicitlyDisabled && endpoints!=null && endpoints.canRead() && capabilities!=null && capabilities.canRead()
				&& lastConfirmedReadAt>=0 && age>=0;
		boolean fresh=confirmed && !capabilityUnavailable && age<TTL_MS;
		boolean display=confirmed && age<DISPLAY_GRACE_MS;
		State presentation=explicitlyDisabled || !active ? State.LOCAL_ONLY
				: capabilityUnavailable || !routing.fresh && !routing.loading || confirmed && !fresh ? State.UNAVAILABLE : state;
		return new Snapshot(presentation,unavailableCapabilities==null ? capabilities : unavailableCapabilities,options,selection,consentSaving,
				generation,endpoints,current && routing.fresh && routing.leaseEpoch==endpointLeaseEpoch,fresh,display,explicitlyDisabled,readEpoch,writeEpoch);
	}
	public synchronized Cancelable observe(Consumer<Snapshot> observer){
		observers.add(observer); observer.accept(getSnapshot());
		return ()->{ synchronized(NBWForumOptionsRepository.this){ observers.remove(observer); } };
	}
	private void updateWorkEpochs(Snapshot status){
		boolean readLost=!status.canRead() && readWasLive;
		boolean writeLost=!status.canWrite() && writeWasLive;
		readWasLive=status.canRead(); writeWasLive=status.canWrite();
		if(readLost) readEpoch+=2;
		if(writeLost) writeEpoch+=2;
		if(readLost) cancelOptions();
		if(readLost || writeLost){
			var canceled=new ArrayList<Cancelable>();
			remoteRequests.entrySet().removeIf(entry->{
				if(!readLost && !entry.getValue()) return false;
				canceled.add(entry.getKey());
				return true;
			});
			for(Cancelable request:canceled) request.cancel();
		}
		if(!status.canWrite() && consentSaving){
			var done=cancelConsent();
			if(done!=null) handler.post(()->done.accept(false));
		}
	}

	private void publish(){
		updateWorkEpochs(getSnapshot());
		Snapshot status=getSnapshot();
		handler.removeCallbacks(permissionDeadline);
		if(active && status.canDisplayRemote){
			long age=clock.getAsLong()-lastConfirmedReadAt;
			long deadline=status.canRead() ? TTL_MS : DISPLAY_GRACE_MS;
			if(age<deadline) handler.postDelayed(permissionDeadline,deadline-age);
		}
		for(Consumer<Snapshot> observer:new ArrayList<>(observers)) dispatch.accept(()->{
			synchronized(NBWForumOptionsRepository.this){
				if(observers.contains(observer) && status.generation==generation) observer.accept(getSnapshot());
			}
		});
	}
	public synchronized void activate(){
		if(!active){
			active=true;
			endpointSubscription=endpointRepository.observe(this::routingChanged);
		}
		refreshIfExpired();
	}
	private synchronized void routingChanged(NBWEndpointsRepository.Snapshot value){
		if(!active) return;
		var latest=endpointRepository.getSnapshot();
		if(value.generation!=latest.generation || value.confirmation<latest.confirmation) return;
		// Use the current deadline, not the freshness bit that an asynchronous observer captured.
		value=latest;
		boolean changed=endpointGeneration!=value.generation || !Objects.equals(endpoints,value.endpoints);
		if(changed){
			invalidate(); capabilityDiscovery=-1; pendingDiscovery=null;
			endpoints=value.endpoints; endpointGeneration=value.generation; endpointLeaseEpoch=value.leaseEpoch;
			explicitlyDisabled=value.explicitlyDisabled(); state=State.LOADING;
		}else if(endpointLeaseEpoch!=value.leaseEpoch){
			// Recovery after a public lease gap cannot reuse a pre-gap capability or request.
			updateWorkEpochs(snapshot(value));
			retireCapabilityFlight();
			endpointLeaseEpoch=value.leaseEpoch;
			capabilityUnavailable=true;
		}
		if(value.explicitlyDisabled()){
			confirmLocalOnly();
			return;
		}
		if(value.canRead() && !value.loading && !value.refreshFailed && value.confirmation>capabilityDiscovery){
			if(capabilityLoading) pendingDiscovery=value;
			else{ refreshCapabilities(value); return; }
		}
		publish();
	}
	public synchronized void deactivate(){
		active=false;
		if(endpointSubscription!=null){ endpointSubscription.cancel(); endpointSubscription=null; }
		invalidate(); endpoints=null; endpointGeneration=-1; explicitlyDisabled=false; state=State.UNAVAILABLE;
		publish();
	}
	public synchronized void refreshIfExpired(){
		if(!active) return;
		endpointRepository.refreshIfExpired(); refreshCapabilitiesIfExpired();
	}
	private void refreshCapabilitiesIfExpired(){
		var routing=endpointRepository.getSnapshot();
		long ttl=endpoints==null ? TTL_MS : Math.min(TTL_MS,endpoints.ttlSeconds*1000L);
		if(!active || !routing.canRead() || routing.generation!=endpointGeneration || routing.leaseEpoch!=endpointLeaseEpoch
				|| capabilityLoading || clock.getAsLong()-lastAttempt<ttl) return;
		refreshCapabilities(routing);
	}
	/** Explicit connection/consent completion. The discovery observer starts the one capability read. */
	public synchronized void refreshNow(){ if(active) endpointRepository.refreshNow(); }

	/** Authorization must pass the new discovery GET and still own the live write ticket. */
	public void refreshBeforeAuthorization(Consumer<Snapshot> done){
		Snapshot before=getSnapshot();
		endpointRepository.refreshNow(value->{ synchronized(NBWForumOptionsRepository.this){
			var latest=endpointRepository.getSnapshot();
			Snapshot after=snapshot(latest);
			boolean allowed=before.canWrite() && after.canWrite() && value.canWrite() && value.confirmation==latest.confirmation
					&& value.generation==latest.generation && value.leaseEpoch==latest.leaseEpoch
					&& before.generation==after.generation && before.writeEpoch==after.writeEpoch;
			done.accept(allowed ? after : after.withoutAuthority());
		} });
	}

	private void refreshCapabilities(NBWEndpointsRepository.Snapshot routing){
		long ticket=generation, attempt=++capabilityAttempt;
		capabilityDiscovery=routing.confirmation;
		capabilityLoading=true; lastAttempt=clock.getAsLong(); state=options==null ? State.LOADING : State.STALE; publish();
		Cancelable call=transport.capabilities(new Result<>(){
			private boolean complete(){
				if(!current(ticket) || attempt!=capabilityAttempt || !capabilityLoading) return false;
				capabilityLoading=false; capabilityCall=null;
				return true;
			}
			public void success(NBWCapabilities value){ synchronized(NBWForumOptionsRepository.this){
				if(!complete()) return;
				try{ value.postprocess(); }catch(Exception invalid){
					capabilitiesFailed(null);
					refreshPendingDiscovery();
					return;
				}
				applyCapabilities(value);
				refreshPendingDiscovery();
			} }
			public void failure(ErrorResponse error){ synchronized(NBWForumOptionsRepository.this){
				if(!complete()) return;
				capabilitiesFailed(error);
				refreshPendingDiscovery();
			} }
		});
		if(current(ticket) && attempt==capabilityAttempt && capabilityLoading) capabilityCall=call;
		else if(attempt!=capabilityAttempt) call.cancel();
	}

	private void refreshPendingDiscovery(){
		var pending=pendingDiscovery;
		pendingDiscovery=null;
		if(pending!=null) routingChanged(pending);
	}

	private void applyCapabilities(NBWCapabilities value){
		if(!value.canRead()){
			// Older backends used local_only for both a policy decision and a storage failure.
			if(Set.of("global_local_only","default_local_only","legacy_version_local_only").contains(value.reason)) confirmLocalOnly();
			else capabilitiesFailed(null);
			return;
		}
		long now=clock.getAsLong();
		// If the timer was delayed, close the old request epochs before issuing new authority.
		updateWorkEpochs(getSnapshot());
		boolean grantUnknown="unavailable".equals(value.authorization.state);
		boolean bindingUnknown="unknown".equals(value.binding.state);
		boolean scopeChanged=capabilities!=null && (!Objects.equals(capabilities.policyRevision,value.policyRevision)
				|| !Objects.equals(capabilities.remoteMode,value.remoteMode) || !Objects.equals(capabilities.binding.state,value.binding.state)
				|| !Objects.equals(capabilities.binding.uid,value.binding.uid));
		boolean grantLost=capabilities!=null && !grantUnknown && (capabilities.hasGrant() && !value.hasGrant()
				|| "revoked".equals(value.authorization.state) && !"revoked".equals(capabilities.authorization.state));
		if(scopeChanged || grantLost || lastConfirmedReadAt>=0 && now-lastConfirmedReadAt>=DISPLAY_GRACE_MS){
			invalidate(); lastAttempt=now;
		}
		if(grantUnknown || bindingUnknown){
			// Don't replace the last confirmed binding/grant or renew either deadline on an inconclusive read.
			unavailableCapabilities=value;
			capabilitiesFailed(null);
			return;
		}
		explicitlyDisabled=false; capabilityUnavailable=false; unavailableCapabilities=null; capabilities=value;
		lastConfirmedReadAt=now;
		if(options==null || now-lastOptions>=Math.max(1000,Math.min(TTL_MS,endpoints.ttlSeconds*1000L)-1000)) loadOptions();
		else{ state=State.READY; publish(); }
	}

	private void capabilitiesFailed(ErrorResponse error){
		if(error instanceof MastodonErrorResponse http && (http.httpStatus==401 || http.httpStatus==403)){
			invalidate(); lastAttempt=clock.getAsLong();
		}
		capabilityUnavailable=true; publish();
	}
	private void loadOptions(){
		if(!getSnapshot().canRead() || optionsLoading){ publish(); return; }
		long ticket=generation, epoch=readEpoch, attempt=++optionsAttempt;
		optionsLoading=true; state=options==null ? State.LOADING : State.STALE; publish();
		Cancelable call=transport.options(new Result<>(){
			private boolean complete(){
				if(!current(ticket) || !optionsLoading || optionsAttempt!=attempt) return false;
				optionsLoading=false; optionsCall=null;
				if(isCurrentRemote(epoch,false)) return true;
				state=State.STALE; publish();
				return false;
			}
			public void success(NBWForumOptions value){ synchronized(NBWForumOptionsRepository.this){
				if(!complete()) return;
				try{ value.postprocess(); }catch(Exception invalid){ state=State.STALE; publish(); return; }
				options=value; lastOptions=clock.getAsLong(); state=State.READY; publish();
			} }
			public void failure(ErrorResponse error){ synchronized(NBWForumOptionsRepository.this){
				if(!complete()) return;
				state=State.STALE; publish();
			} }
		});
		if(current(ticket) && optionsLoading && optionsAttempt==attempt) optionsCall=call;
		else if(optionsAttempt!=attempt) call.cancel();
	}
	/** A validated policy response can retire a display immediately, independently of discovery. */
	public synchronized void confirmLocalOnly(){
		if(!active) return;
		if(!explicitlyDisabled) invalidate();
		explicitlyDisabled=true; state=State.LOCAL_ONLY; publish();
	}
	private boolean current(long ticket){
		var routing=endpointRepository.getSnapshot();
		return active && generation==ticket && endpointGeneration==routing.generation && endpointLeaseEpoch==routing.leaseEpoch;
	}

	private void retireCapabilityFlight(){
		capabilityAttempt++;
		var previous=capabilityCall;
		capabilityCall=null; capabilityLoading=false; pendingDiscovery=null;
		if(previous!=null) previous.cancel();
	}

	private void cancelOptions(){
		optionsAttempt++;
		var previous=optionsCall;
		optionsCall=null; optionsLoading=false;
		if(previous!=null) previous.cancel();
	}

	private Consumer<Boolean> cancelConsent(){
		consentAttempt++;
		var request=consentCall;
		Consumer<Boolean> done=consentResult;
		consentCall=null; consentResult=null; consentSaving=false;
		if(request!=null) request.cancel();
		return done;
	}

	private void invalidate(){
		long confirmation=capabilityDiscovery;
		var pending=pendingDiscovery;
		generation++; readEpoch+=2; writeEpoch+=2; readWasLive=writeWasLive=false;
		retireCapabilityFlight(); cancelOptions();
		var done=cancelConsent();
		capabilities=unavailableCapabilities=null; options=null; lastConfirmedReadAt=-1; lastAttempt=lastOptions=-TTL_MS; capabilityUnavailable=false;
		capabilityDiscovery=confirmation; pendingDiscovery=pending;
		var canceled=new ArrayList<>(remoteRequests.keySet());
		remoteRequests.clear();
		for(Cancelable request:canceled) request.cancel();
		invalidateRemote.run();
		if(done!=null) handler.post(()->done.accept(false));
	}
	public synchronized boolean select(NBWSelection value){
		if(value==null || value.isManual() && !value.isLegal(options)) return false;
		selection=value; store.save(value); publish(); return true;
	}
	/** Only a user's affirmative/negative control calls this. No implicit default acceptance. */
	public synchronized void setFallbackConsent(boolean accepted, Consumer<Boolean> done){
		Snapshot status=getSnapshot();
		if(consentSaving || !status.canWrite()){ done.accept(false); return; }
		long epoch=status.writeEpoch, attempt=++consentAttempt;
		consentResult=done; consentSaving=true; publish();
		if(!isCurrentRemote(epoch,true) || consentAttempt!=attempt) return;
		Cancelable call=transport.consent(accepted, new Result<>(){
			private void complete(boolean ok){
				if(!consentSaving || consentAttempt!=attempt) return;
				boolean confirmed=ok && isCurrentRemote(epoch,true);
				consentCall=null; consentResult=null; consentSaving=false;
				// A local boolean is not authoritative consent. Only re-read metadata, never resend the PUT.
				done.accept(confirmed);
				if(confirmed) refreshNow();
				publish();
			}
			public void success(Object ignored){ synchronized(NBWForumOptionsRepository.this){ complete(true); } }
			public void failure(ErrorResponse error){ synchronized(NBWForumOptionsRepository.this){ complete(false); } }
		});
		if(consentSaving && consentAttempt==attempt) consentCall=call;
		else if(consentAttempt!=attempt) call.cancel();
	}

	public synchronized long registerRemote(Cancelable request, boolean write){
		Snapshot status=getSnapshot();
		if(!(write ? status.canWrite() : status.canRead())) return -1;
		remoteRequests.put(request,write);
		return write ? status.writeEpoch : status.readEpoch;
	}
	public synchronized boolean isCurrentRemote(long ticket){ return isCurrentRemote(ticket,(ticket&1)==0); }
	public synchronized boolean isCurrentRemote(long ticket,boolean write){
		var status=getSnapshot();
		return write ? ticket==status.writeEpoch && status.canWrite() : ticket==status.readEpoch && status.canRead();
	}
	public synchronized void finishRemote(Cancelable request){ remoteRequests.remove(request); }
}
