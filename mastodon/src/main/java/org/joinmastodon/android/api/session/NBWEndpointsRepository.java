package org.joinmastodon.android.api.session;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import org.joinmastodon.android.api.requests.nbw.GetNBWEndpoints;
import org.joinmastodon.android.api.requests.nbw.NBWLoginRequest;
import org.joinmastodon.android.model.NBWEndpoints;
import org.joinmastodon.android.ui.utils.UiUtils;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

import me.grishka.appkit.api.Callback;
import me.grishka.appkit.api.ErrorResponse;

/** One public, identity-free snapshot. Session grants remain in the account-owned repository. */
public final class NBWEndpointsRepository{
	public interface Transport{ NBWForumOptionsRepository.Cancelable load(NBWForumOptionsRepository.Result<NBWEndpoints> result); }
	public static final class Snapshot{
		public final NBWEndpoints endpoints;
		public final long generation, leaseEpoch, confirmation;
		public final boolean loading, fresh, refreshFailed;
		Snapshot(NBWEndpoints endpoints,long generation,long leaseEpoch,long confirmation,boolean loading,boolean fresh,boolean refreshFailed){
			this.endpoints=endpoints; this.generation=generation; this.leaseEpoch=leaseEpoch; this.confirmation=confirmation;
			this.loading=loading; this.fresh=fresh; this.refreshFailed=refreshFailed;
		}
		public boolean canRead(){ return fresh && endpoints!=null && endpoints.canRead(); }
		public boolean canWrite(){ return fresh && endpoints!=null && endpoints.canWrite(); }
		public boolean explicitlyDisabled(){ return endpoints!=null && "local_only".equals(endpoints.remoteMode); }
	}
	private static NBWEndpointsRepository instance;
	public static synchronized NBWEndpointsRepository getInstance(){
		if(instance==null) instance=new NBWEndpointsRepository(result->{
			GetNBWEndpoints request=new GetNBWEndpoints();
			request.setCallback(new Callback<>(){
				@Override public void onSuccess(NBWEndpoints value){ result.success(value); }
				@Override public void onError(ErrorResponse error){ result.failure(); }
			}).execNoAuth(NBWLoginRequest.DOMAIN);
			return request::cancel;
		},SystemClock::elapsedRealtime,UiUtils::runOnUiThread);
		return instance;
	}
	private final Transport transport;
	private final LongSupplier clock;
	private final Consumer<Runnable> dispatch;
	private final Handler handler=new Handler(Looper.getMainLooper());
	private final Set<Consumer<Snapshot>> observers=new HashSet<>();
	private final ArrayList<Consumer<Snapshot>> waiters=new ArrayList<>();
	private NBWEndpoints endpoints;
	private long generation=1, leaseEpoch=1, confirmation, expiresAt, retryAfter;
	private boolean loading;
	private final Set<Object> foregroundOwners=java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
	private static final long MAX_RENEWAL_LEAD_MS=5000;
	private final Runnable expiry=()->refreshNow();
	private final Runnable deadline=this::onDeadline;
	private void onDeadline(){
		synchronized(this){ if(endpoints==null || clock.getAsLong()<expiresAt) return; }
		emit(); // Absolute expiry is never extended by a pending or failed renewal.
	}
	private void scheduleLocked(){
		handler.removeCallbacks(expiry); handler.removeCallbacks(deadline);
		if(observers.isEmpty()) return;
		long now=clock.getAsLong(), remaining=expiresAt-now;
		// Background playback still needs to hear a hard deadline, but never starts a poll.
		if(endpoints!=null && remaining>0) handler.postDelayed(deadline,remaining);
		if(foregroundOwners.isEmpty()) return;
		if(endpoints!=null && remaining>0){
			// Leave time for both discovery and its authenticated capability read. A short
			// server TTL still gets a bounded lead, not a tight renewal loop.
			long lead=Math.min(MAX_RENEWAL_LEAD_MS,endpoints.ttlSeconds*1000L/5);
			if(!loading) handler.postDelayed(expiry,Math.max(1,Math.max(remaining-lead,retryAfter-now)));
		}else if(!loading) handler.postDelayed(expiry,Math.max(1,retryAfter==0 ? 30000 : retryAfter-now));
	}

	public NBWEndpointsRepository(Transport transport,LongSupplier clock,Consumer<Runnable> dispatch){ this.transport=transport; this.clock=clock; this.dispatch=dispatch; }
	public synchronized Snapshot getSnapshot(){ return new Snapshot(endpoints,generation,leaseEpoch,confirmation,loading,endpoints!=null && clock.getAsLong()<expiresAt,retryAfter!=0); }
	public NBWForumOptionsRepository.Cancelable observe(Consumer<Snapshot> observer){
		Snapshot snapshot;
		synchronized(this){ observers.add(observer); snapshot=getSnapshot(); scheduleLocked(); }
		observer.accept(snapshot);
		return ()->{ synchronized(NBWEndpointsRepository.this){ observers.remove(observer); if(observers.isEmpty()){ handler.removeCallbacks(expiry); handler.removeCallbacks(deadline); } } };
	}
	private void emit(){
		Snapshot value; ArrayList<Consumer<Snapshot>> listeners;
		synchronized(this){ value=getSnapshot(); listeners=new ArrayList<>(observers); }
		for(Consumer<Snapshot> observer:listeners) dispatch.accept(()->{
			// Never call session code with the public-repository monitor held (session -> public is a valid lock order).
			boolean deliver;
			synchronized(NBWEndpointsRepository.this){ deliver=observers.contains(observer) && value.generation==generation; }
			if(deliver) observer.accept(value);
		});
	}
	public void enterForeground(Object owner){
		boolean added;
		synchronized(this){ added=foregroundOwners.add(owner); }
		if(added) refreshNow();
	}
	public synchronized void leaveForeground(Object owner){ foregroundOwners.remove(owner); if(foregroundOwners.isEmpty()) handler.removeCallbacks(expiry); }
	public void refreshIfExpired(){
		synchronized(this){ if(getSnapshot().fresh || clock.getAsLong()<retryAfter) return; }
		refreshNow();
	}
	public void refreshNow(){ refreshNow(null); }
	/** Forced authorization preflight; never replays an OAuth POST. Concurrent callers share this GET only. */
	public void refreshNow(Consumer<Snapshot> done){
		synchronized(this){
			if(done!=null) waiters.add(done);
			if(loading) return;
			loading=true; handler.removeCallbacks(expiry);
		}
		emit();
		transport.load(new NBWForumOptionsRepository.Result<>(){
			@Override public void success(NBWEndpoints value){
				try{ value.postprocess(); }catch(Exception invalid){ complete(null); return; }
				complete(value);
			}
			@Override public void failure(ErrorResponse error){ complete(null); }
		});
	}
	private void complete(NBWEndpoints value){
		ArrayList<Consumer<Snapshot>> callbacks; Snapshot snapshot;
		synchronized(this){
			if(!loading) return;
			// Failed discovery keeps the last route as metadata only. It neither extends the
			// strict request lease nor manufactures a route-generation change.
			if(value!=null){
				long now=clock.getAsLong();
				boolean changed=!java.util.Objects.equals(endpoints,value);
				if(changed) generation++;
				// Detect a gap even if the expiry Runnable was not delivered (background or busy UI).
				if(changed || now>=expiresAt) leaseEpoch++;
				confirmation++;
				endpoints=value;
				expiresAt=now+value.ttlSeconds*1000L;
			}
			loading=false; retryAfter=value==null ? clock.getAsLong()+30000 : 0;
			callbacks=new ArrayList<>(waiters); waiters.clear(); snapshot=getSnapshot(); scheduleLocked();
			if(value==null) snapshot=new Snapshot(endpoints,generation,leaseEpoch,confirmation,false,false,true); // Failed preflight cannot borrow an older lease.
		}
		emit();
		Snapshot completed=snapshot;
		for(Consumer<Snapshot> callback:callbacks) dispatch.accept(()->callback.accept(completed));
	}
}
