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
		public final long generation;
		private final boolean capabilityFresh;
		Snapshot(State state, NBWCapabilities capabilities, NBWForumOptions options, NBWSelection selection, boolean consentSaving, long generation,
				 NBWEndpoints endpoints, boolean endpointsFresh, boolean capabilityFresh, boolean canDisplayRemote, boolean explicitlyDisabled){
			this.state=state; this.capabilities=capabilities; this.options=options; this.selection=selection; this.consentSaving=consentSaving; this.generation=generation;
			this.endpoints=endpoints; this.endpointsFresh=endpointsFresh; this.capabilityFresh=capabilityFresh;
			this.canDisplayRemote=canDisplayRemote; this.explicitlyDisabled=explicitlyDisabled;
		}
		public boolean canRead(){ return !explicitlyDisabled && endpointsFresh && endpoints!=null && endpoints.canRead() && capabilityFresh && capabilities.canRead(); }
		public boolean canWrite(){ return canRead() && endpoints.canWrite() && capabilities.canWrite(); }
		public boolean hasFallbackConsent(){ return capabilities!=null && Boolean.TRUE.equals(capabilities.fallback.consented); }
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
	private long endpointGeneration=-1;
	private final Set<Consumer<Snapshot>> observers=new HashSet<>();
	private final Set<Cancelable> remoteRequests=new HashSet<>();
	private State state=State.UNAVAILABLE;
	private NBWCapabilities capabilities;
	private NBWForumOptions options;
	private NBWSelection selection;
	private Cancelable capabilityCall, optionsCall, consentCall;
	private boolean capabilityLoading, optionsLoading, consentSaving, active, capabilityUnavailable, explicitlyDisabled;
	private long generation=1, remoteEpoch=1, lastAttempt=-TTL_MS, lastOptions=-TTL_MS, lastConfirmedReadAt=-1;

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
				request.setCallback(new Callback<>(){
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

	public synchronized Snapshot getSnapshot(){
		var routing=endpointRepository.getSnapshot();
		boolean current=active && routing.generation==endpointGeneration && Objects.equals(endpoints,routing.endpoints);
		long age=clock.getAsLong()-lastConfirmedReadAt;
		boolean confirmed=current && !explicitlyDisabled && endpoints!=null && endpoints.canRead() && capabilities!=null && capabilities.canRead()
				&& lastConfirmedReadAt>=0 && age>=0;
		boolean fresh=confirmed && !capabilityUnavailable && age<TTL_MS;
		boolean display=confirmed && age<DISPLAY_GRACE_MS;
		State presentation=explicitlyDisabled || !active ? State.LOCAL_ONLY
				: capabilityUnavailable || !routing.fresh && !routing.loading || confirmed && !fresh ? State.UNAVAILABLE : state;
		return new Snapshot(presentation, capabilities, options, selection, consentSaving, generation, endpoints, current && routing.fresh, fresh, display, explicitlyDisabled);
	}
	public synchronized Cancelable observe(Consumer<Snapshot> observer){
		observers.add(observer); observer.accept(getSnapshot());
		return ()->{ synchronized(NBWForumOptionsRepository.this){ observers.remove(observer); } };
	}
	private void publish(){
		Snapshot snapshot=getSnapshot();
		if(!snapshot.canRead() && !remoteRequests.isEmpty()) cancelRemoteRequests();
		handler.removeCallbacks(permissionDeadline);
		if(active && snapshot.canDisplayRemote){
			long age=clock.getAsLong()-lastConfirmedReadAt;
			long deadline=snapshot.canRead() ? TTL_MS : DISPLAY_GRACE_MS;
			if(age<deadline) handler.postDelayed(permissionDeadline,deadline-age);
		}
		for(Consumer<Snapshot> observer:new ArrayList<>(observers)) dispatch.accept(()->{
			synchronized(NBWForumOptionsRepository.this){
				if(observers.contains(observer) && snapshot.generation==generation) observer.accept(getSnapshot());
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
		boolean changed=endpointGeneration!=value.generation || !Objects.equals(endpoints,value.endpoints);
		if(changed){
			invalidate(); endpoints=value.endpoints; endpointGeneration=value.generation;
			explicitlyDisabled=value.explicitlyDisabled(); state=State.LOADING;
		}
		if(value.explicitlyDisabled()){
			confirmLocalOnly();
			return;
		}
		if(value.canRead() && !value.loading && !capabilityLoading && !value.refreshFailed) refreshCapabilities();
		else publish();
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
		if(!active || !routing.canRead() || routing.generation!=endpointGeneration || capabilityLoading || clock.getAsLong()-lastAttempt<ttl) return;
		refreshCapabilities();
	}
	/** Explicit connection/consent completion. Compose opening only observes. */
	public synchronized void refreshNow(){
		if(!active) return;
		endpointRepository.refreshNow(value->{ synchronized(NBWForumOptionsRepository.this){
			if(active && value.canRead() && endpointGeneration==value.generation && !capabilityLoading) refreshCapabilities();
		} });
	}
	/** The GET preflight completes before the caller may construct a new authorization transaction. */
	public void refreshBeforeAuthorization(Consumer<Snapshot> done){
		endpointRepository.refreshNow(value->{ synchronized(NBWForumOptionsRepository.this){
			Snapshot snapshot=getSnapshot();
			done.accept(value.canWrite() ? snapshot : new Snapshot(snapshot.state,snapshot.capabilities,snapshot.options,snapshot.selection,snapshot.consentSaving,
					snapshot.generation,snapshot.endpoints,false,false,snapshot.canDisplayRemote,snapshot.explicitlyDisabled));
		} });
	}
	private void refreshCapabilities(){
		long ticket=generation;
		capabilityLoading=true; lastAttempt=clock.getAsLong(); state=options==null ? State.LOADING : State.STALE; publish();
		Cancelable call=transport.capabilities(new Result<>(){
			public void success(NBWCapabilities value){ synchronized(NBWForumOptionsRepository.this){
				if(!current(ticket) || !capabilityLoading) return;
				capabilityLoading=false; capabilityCall=null;
				try{ value.postprocess(); }catch(Exception invalid){ capabilitiesFailed(null); return; }
				if(!value.canRead()){
					// Older backends used local_only for both a policy decision and a storage failure.
					if(Set.of("global_local_only","default_local_only","legacy_version_local_only").contains(value.reason)) confirmLocalOnly();
					else capabilitiesFailed(null);
					return;
				}
				if(capabilities!=null && (!Objects.equals(capabilities.remoteMode,value.remoteMode)
						|| !Objects.equals(capabilities.binding.uid,value.binding.uid) || capabilities.hasGrant() && !value.hasGrant())){
					invalidate(); lastAttempt=clock.getAsLong();
				}
				explicitlyDisabled=false; capabilityUnavailable=false; capabilities=value;
				lastConfirmedReadAt=clock.getAsLong();
				if(options==null || clock.getAsLong()-lastOptions>=Math.max(1000,Math.min(TTL_MS,endpoints.ttlSeconds*1000L)-1000)) loadOptions();
				else{ state=State.READY; publish(); }
			} }
			public void failure(ErrorResponse error){ synchronized(NBWForumOptionsRepository.this){
				if(!current(ticket) || !capabilityLoading) return;
				capabilityLoading=false; capabilityCall=null; capabilitiesFailed(error);
			} }
		});
		if(current(ticket) && capabilityLoading) capabilityCall=call;
	}
	private void capabilitiesFailed(ErrorResponse error){
		if(error instanceof MastodonErrorResponse http && (http.httpStatus==401 || http.httpStatus==403)){
			invalidate(); lastAttempt=clock.getAsLong();
		}
		capabilityUnavailable=true; publish();
	}
	private void loadOptions(){
		if(!getSnapshot().canRead() || optionsLoading){ publish(); return; }
		long ticket=generation; optionsLoading=true; state=options==null ? State.LOADING : State.STALE; publish();
		Cancelable call=transport.options(new Result<>(){
			public void success(NBWForumOptions value){ synchronized(NBWForumOptionsRepository.this){
				if(!current(ticket) || !optionsLoading) return;
				optionsLoading=false; optionsCall=null;
				try{ value.postprocess(); }catch(Exception invalid){ state=State.STALE; publish(); return; }
				options=value; lastOptions=clock.getAsLong(); state=State.READY; publish();
			} }
			public void failure(ErrorResponse error){ synchronized(NBWForumOptionsRepository.this){
				if(!current(ticket) || !optionsLoading) return;
				optionsLoading=false; optionsCall=null; state=State.STALE; publish();
			} }
		});
		if(current(ticket) && optionsLoading) optionsCall=call;
	}
	/** A validated policy response can retire a display immediately, independently of discovery. */
	public synchronized void confirmLocalOnly(){
		if(!active) return;
		if(!explicitlyDisabled) invalidate();
		explicitlyDisabled=true; state=State.LOCAL_ONLY; publish();
	}
	private boolean current(long ticket){ return active && generation==ticket && endpointGeneration==endpointRepository.getSnapshot().generation; }
	private void cancelRemoteRequests(){
		remoteEpoch++;
		var canceled=new ArrayList<>(remoteRequests);
		remoteRequests.clear();
		for(Cancelable request:canceled) request.cancel();
	}
	private void invalidate(){
		generation++;
		if(capabilityCall!=null) capabilityCall.cancel(); if(optionsCall!=null) optionsCall.cancel(); if(consentCall!=null) consentCall.cancel();
		capabilityCall=optionsCall=consentCall=null; capabilityLoading=optionsLoading=consentSaving=false;
		capabilities=null; options=null; lastConfirmedReadAt=-1; lastAttempt=lastOptions=-TTL_MS; capabilityUnavailable=false;
		cancelRemoteRequests();
		invalidateRemote.run();
	}
	public synchronized boolean select(NBWSelection value){
		if(value==null || value.isManual() && !value.isLegal(options)) return false;
		selection=value; store.save(value); publish(); return true;
	}
	/** Only a user's affirmative/negative control calls this. No implicit default acceptance. */
	public synchronized void setFallbackConsent(boolean accepted, Consumer<Boolean> done){
		if(!active || consentSaving || !getSnapshot().canWrite()){ done.accept(false); return; }
		long ticket=generation; consentSaving=true; publish();
		Cancelable call=transport.consent(accepted, new Result<>(){
			public void success(Object ignored){ synchronized(NBWForumOptionsRepository.this){
				if(!current(ticket) || !consentSaving) return;
				consentCall=null; consentSaving=false;
				// Re-read authenticated state. A local boolean is not authoritative consent.
				done.accept(true); refreshNow(); publish();
			} }
			public void failure(ErrorResponse error){ synchronized(NBWForumOptionsRepository.this){
				if(!current(ticket) || !consentSaving) return;
				consentCall=null; consentSaving=false; done.accept(false); publish();
			} }
		});
		if(current(ticket) && consentSaving) consentCall=call;
	}
	public synchronized long registerRemote(Cancelable request, boolean write){
		if(!active || !(write ? getSnapshot().canWrite() : getSnapshot().canRead())) return -1;
		remoteRequests.add(request); return remoteEpoch;
	}
	public synchronized boolean isCurrentRemote(long ticket){ return ticket==remoteEpoch && getSnapshot().canRead(); }
	public synchronized void finishRemote(Cancelable request){ remoteRequests.remove(request); }
}
