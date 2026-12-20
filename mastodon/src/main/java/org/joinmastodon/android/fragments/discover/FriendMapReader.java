package org.joinmastodon.android.fragments.discover;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import org.joinmastodon.android.R;
import org.joinmastodon.android.api.MastodonAPIRequest;
import org.joinmastodon.android.api.MastodonErrorResponse;
import org.joinmastodon.android.api.requests.map.MapRequest;
import org.joinmastodon.android.model.map.FriendMapStore;
import org.joinmastodon.android.model.map.MapSync;
import org.joinmastodon.android.ui.map.MapProvider.CameraState;

import java.util.Collections;

import me.grishka.appkit.api.Callback;
import me.grishka.appkit.api.ErrorResponse;

/** Camera work, authority checks and manual refresh share one bounded read pipeline. */
final class FriendMapReader{
	interface Host{
		boolean readable();
		void display(FriendMapStore.Frame frame,CameraState camera,boolean loading,boolean refreshing,boolean retry);
		void hidePeople();
		void message(int resource);
		void onAccessError(ErrorResponse error);
	}
	private final String accountID;
	private final FriendMapStore store;
	private final Host host;
	private final Handler main=new Handler(Looper.getMainLooper());
	private final Runnable settle=()->load(false);
	private final Runnable check=this::renew;
	private final Runnable expiry=this::expire;
	private final Runnable timeout=this::timeout;
	private CameraState camera;
	private FriendMapStore.Region region;
	private FriendMapStore.Batch batch;
	private MastodonAPIRequest<MapSync.Reply> request;
	private boolean moving,closed,retry,resetAttempted,refreshQueued,quarantined,emptyFrame;
	private long visibleUntil,backoffUntil;
	private int errorMessage;

	FriendMapReader(String accountID,FriendMapStore store,Host host){
		this.accountID=accountID; this.store=store; this.host=host;
	}
	private static long now(){ return SystemClock.elapsedRealtime(); }
	private boolean live(){ return !closed && host.readable(); }
	boolean canInteract(){ return live() && now()<visibleUntil; }
	void moving(){
		moving=true;
		main.removeCallbacks(settle);
	}
	void viewport(CameraState value){
		if(!live() || value==null) return;
		moving=false;
		long time=now();
		FriendMapStore.Region next=store.region(value,time);
		if(next==null){
			cancelBatch(); main.removeCallbacksAndMessages(null); region=null; visibleUntil=0;
			host.hidePeople(); host.message(R.string.map_sync_retry); return;
		}
		boolean changed=region==null || !region.keys().equals(next.keys());
		camera=value; region=next;
		if(changed){
			resetAttempted=false;
			if(time>=backoffUntil){
				retry=false;
				if(errorMessage!=0) host.message(0);
				errorMessage=0;
			}
			if(batch!=null && Collections.disjoint(batch.region().expanded(),region.keys())) cancelBatch();
		}
		main.removeCallbacks(settle);
		FriendMapStore.Frame frame=render();
		if(batch==null && refreshQueued){ refreshQueued=false; refresh(); }
		else if(batch==null && !retry && (!frame.complete() || frame.renew()<=time)) main.postDelayed(settle,380);
	}
	void refresh(){
		if(!live() || region==null || moving || now()<backoffUntil) return;
		if(batch!=null){ if(!batch.manual()) refreshQueued=true; return; }
		resetAttempted=false; retry=false; errorMessage=0; host.message(0);
		load(true);
	}
	private FriendMapStore.Frame render(){
		long time=now();
		FriendMapStore.Frame frame=quarantined ? new FriendMapStore.Frame(java.util.List.of(),false,Long.MAX_VALUE,Long.MAX_VALUE,0) : store.frame(region,time);
		visibleUntil=frame.expires()==Long.MAX_VALUE?0:frame.expires();
		boolean loading=batch!=null || (!frame.complete() && !retry);
		host.display(frame,camera,loading,batch!=null && batch.manual(),retry);
		main.removeCallbacks(expiry); main.removeCallbacks(check);
		emptyFrame=frame.points().isEmpty() && frame.groups().isEmpty();
		if(visibleUntil>0){
			main.postDelayed(expiry,Math.max(0,visibleUntil-time));
			if(!emptyFrame && !retry && batch==null && frame.complete() && frame.renew()<visibleUntil)
				main.postDelayed(check,Math.max(1,frame.renew()-time));
		}
		return frame;
	}
	private void renew(){
		if(!live() || batch!=null || region==null) return;
		if(now()>=visibleUntil){ expire(); return; }
		if(moving){ main.postDelayed(check,500); return; }
		load(false);
	}
	private void expire(){
		if(closed || region==null) return;
		if(!live()){ close(); host.hidePeople(); return; }
		if(visibleUntil>now()){ main.postDelayed(expiry,visibleUntil-now()); return; }
		visibleUntil=0;
		host.hidePeople();
		if(batch!=null) return;
		store.expire(now());
		if(emptyFrame && !retry){
			// A verified empty area becomes unknown at expiry; do not poll it for new people.
			host.display(new FriendMapStore.Frame(java.util.List.of(),false,Long.MAX_VALUE,Long.MAX_VALUE,0),camera,false,false,false);
			return;
		}
		if(retry || moving){
			if(retry) errorMessage=R.string.map_sync_expired;
			render();
			if(retry) host.message(errorMessage);
			return;
		}
		load(false);
	}
	private void load(boolean manual){
		main.removeCallbacks(settle);
		if(!live() || region==null || batch!=null || moving || now()<backoffUntil || !manual && retry) return;
		batch=store.begin(region,manual,now());
		render();
		if(batch==null) return;
		dispatch(batch);
	}
	private void dispatch(FriendMapStore.Batch work){
		if(!live() || batch!=work || !work.current()){ cancelBatch(); return; }
		FriendMapStore.Query query=work.query();
		long sent=now();
		if(sent>=work.deadline()){ failed(R.string.map_sync_retry); return; }
		main.removeCallbacks(timeout);
		main.postDelayed(timeout,Math.min(30_000,work.deadline()-sent));
		MastodonAPIRequest<MapSync.Reply> call=MapRequest.sync(query.intent(),work.version(),query.tiles(),query.cursor(),work.enhanced());
		request=call;
		call.setCallback(new Callback<>(){
			private boolean accepts(){ return live() && request==call && work==batch && work.current(); }
			@Override public void onSuccess(MapSync.Reply reply){
				if(!accepts()) return;
				request=null;
				FriendMapStore.Result result=work.accept(reply,sent,now(),System.currentTimeMillis());
				if(result==FriendMapStore.Result.DONE && moving){
					main.removeCallbacks(timeout); batch=null;
					if(quarantined || work.manual() && hasReplacement(reply)){
						quarantined=false; visibleUntil=0; host.hidePeople();
					}
					return;
				}
				switch(result){
					case MORE -> {
						if(work.manual() && query.cursor()==null && hasReplacement(reply)){
							quarantined=true; visibleUntil=0; host.hidePeople(); render();
						}
						dispatch(work);
					}
					case DONE -> {
						main.removeCallbacks(timeout); batch=null; retry=false; quarantined=false;
						if(errorMessage!=0 || work.manual()) host.message(0);
						errorMessage=0;
						FriendMapStore.Frame frame=render();
						if(refreshQueued){ refreshQueued=false; load(true); }
						else if(!moving && !frame.complete()) main.postDelayed(settle,380);
					}
					case INVALIDATED -> reset();
					case LIMIT -> failed(R.string.map_sync_too_dense);
					case STALE,INVALID -> failed(R.string.map_sync_retry);
				}
			}
			@Override public void onError(ErrorResponse error){
				if(!accepts()) return;
				request=null;
				int status=error instanceof MastodonErrorResponse response?response.httpStatus:-1;
				if(status==409 && error instanceof MapRequest.MapErrorResponse map && "map_sync_reset".equals(map.code)){ reset(); return; }
				if(status==401 || status==403 || status==409){
					close(); host.hidePeople(); host.onAccessError(error); return;
				}
				if(status==429) backoffUntil=now()+60_000;
				if(status==422 && error instanceof MapRequest.MapErrorResponse map && "map_sync_too_dense".equals(map.code)){
					failed(R.string.map_sync_too_dense); return;
				}
				failed(work.manual() && canInteract()?R.string.map_sync_update_failed:R.string.map_sync_retry);
			}
		}).exec(accountID);
	}
	private static boolean hasReplacement(MapSync.Reply reply){
		for(MapSync.Tile t:reply.tiles) if("replace".equals(t.state) || "overview".equals(t.state)) return true;
		return false;
	}
	private void reset(){
		cancelBatch(); store.discardTiles(); visibleUntil=0; host.hidePeople();
		if(resetAttempted){ failed(R.string.map_sync_retry); return; }
		resetAttempted=true;
		if(!moving) load(false);
	}
	private void timeout(){
		if(closed || batch==null) return;
		if(live()) failed(R.string.map_sync_retry);
		else{ close(); host.hidePeople(); }
	}
	private void failed(int message){
		cancelBatch(); retry=true;
		if(visibleUntil<=now()){
			if(visibleUntil!=0 && message!=R.string.map_sync_too_dense) message=R.string.map_sync_expired;
			visibleUntil=0; host.hidePeople();
		}
		errorMessage=message;
		render(); host.message(message);
	}
	private void cancelBatch(){
		if(quarantined){ store.discardTiles(); quarantined=false; }
		main.removeCallbacks(timeout);
		MastodonAPIRequest<?> old=request; request=null; batch=null; refreshQueued=false;
		if(old!=null) old.cancel();
	}
	void trim(){
		cancelBatch(); main.removeCallbacks(settle);
		store.trim(region,now());
		if(live() && region!=null){
			FriendMapStore.Frame frame=render();
			if(!moving && !retry && !frame.complete()) main.postDelayed(settle,380);
		}
	}
	void invalidate(){ if(live() && region!=null) reset(); }
	void close(){
		closed=true; visibleUntil=0; cancelBatch(); main.removeCallbacksAndMessages(null);
	}
}
