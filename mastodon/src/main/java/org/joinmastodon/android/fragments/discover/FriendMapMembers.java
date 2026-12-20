package org.joinmastodon.android.fragments.discover;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import org.joinmastodon.android.api.MastodonAPIRequest;
import org.joinmastodon.android.api.MastodonErrorResponse;
import org.joinmastodon.android.api.requests.map.MapRequest;
import org.joinmastodon.android.model.map.MapModels;
import org.joinmastodon.android.model.map.MapSync;

import java.util.ArrayList;
import java.util.List;

import me.grishka.appkit.api.Callback;
import me.grishka.appkit.api.ErrorResponse;

/** An explicitly opened group has its own shorter-lived, single-page list. It is never merged into map tiles. */
final class FriendMapMembers{
	interface Host{
		boolean active(FriendMapMembers source);
		void show(List<MapModels.Point> people,long count,boolean previous,boolean next);
		void dismiss(ErrorResponse failure,boolean stale);
	}
	private final String accountID;
	private final long version;
	private final Host host;
	final MapModels.Group group;
	private final Handler main=new Handler(Looper.getMainLooper());
	private final ArrayList<String> cursors=new ArrayList<>();
	private final ArrayList<Integer> counts=new ArrayList<>();
	private final ArrayList<long[]> named=new ArrayList<>();
	private final Runnable expiry=()->finish(null,true);
	private final Runnable timeout=()->finish(null,false);
	private MastodonAPIRequest<MapSync.Reply> pending;
	private String token;
	private List<MapModels.Point> visible=List.of();
	private long deadline=Long.MAX_VALUE;
	private int position=-1;
	private boolean closed;
	private int hiddenWindows;

	FriendMapMembers(String accountID,long version,MapModels.Group group,Host host){
		this.accountID=accountID; this.version=version; this.group=group; this.host=host;
		cursors.add(null);
	}
	boolean contains(MapModels.Point person){
		return !closed && host.active(this) && SystemClock.elapsedRealtime()<deadline && visible.contains(person);
	}
	void turn(boolean forward){
		if(closed || pending!=null || !host.active(this)) return;
		int target=position+(forward?1:visible.isEmpty()?0:-1);
		if(target<0 || target>=cursors.size()) return;
		if(!forward && target==0 && token!=null){
			// There is no cursor for page zero. Start a new authorized list instead of replaying cached people.
			cursors.clear(); cursors.add(null); counts.clear(); named.clear(); token=null;
		}
		request(target);
	}
	private boolean record(int target,MapSync.Tile tile){
		while(counts.size()>target){ counts.remove(counts.size()-1); named.remove(named.size()-1); }
		int total=tile.points.size();
		for(int count:counts) total+=count;
		if(total>group.count || tile.complete && total!=group.count) return false;
		// Retain only numeric IDs for duplicate checks, not off-page profiles or anonymous handles.
		long[] ids=new long[tile.points.size()]; int size=0;
		for(MapModels.Point p:tile.points) if(!p.anonymous){
			try{ ids[size++]=Long.parseLong(p.id); }
			catch(NumberFormatException invalid){ return false; }
		}
		java.util.Arrays.sort(ids,0,size);
		for(long[] page:named) for(long id:page) if(java.util.Arrays.binarySearch(ids,0,size,id)>=0) return false;
		if(!tile.points.isEmpty()){
			counts.add(tile.points.size()); named.add(java.util.Arrays.copyOf(ids,size));
		}
		return true;
	}
	private void request(int target){
		long sent=SystemClock.elapsedRealtime();
		if(sent>=deadline || target>=256){ finish(null,true); return; }
		String cursor=cursors.get(target),intent=cursor==null?"members":"page";
		List<MapSync.TileRequest> keys=List.of(new MapSync.TileRequest(group.key,token));
		MastodonAPIRequest<MapSync.Reply> call=MapRequest.sync(intent,version,keys,cursor,true);
		pending=call;
		main.postDelayed(timeout,21_000);
		call.setCallback(new Callback<>(){
			private boolean current(){ return !closed && pending==call && host.active(FriendMapMembers.this); }
			@Override public void onSuccess(MapSync.Reply reply){
				if(!current()) return;
				main.removeCallbacks(timeout); pending=null;
				if(reply==null || !reply.matches(intent,version,keys,true)){ finish(null,true); return; }
				MapSync.Tile tile=reply.tiles.get(0);
				deadline=Math.min(deadline,sent+reply.validForMs);
				long remaining=deadline-SystemClock.elapsedRealtime();
				if(remaining<=0 || tile.snapshotToken!=null || !tile.complete && cursors.subList(0,target+1).contains(tile.nextCursor)
						|| !record(target,tile)){
					finish(null,true); return;
				}
				main.removeCallbacks(expiry); main.postDelayed(expiry,remaining);
				token=tile.token;
				while(cursors.size()>target+1) cursors.remove(cursors.size()-1);
				if(tile.points.isEmpty()){
					if(tile.complete){ finish(null,true); return; }
					// A filtered window consumes scan budget, not a visible page. Resume from its cursor on demand.
					cursors.set(target,tile.nextCursor);
					if(++hiddenWindows<=4){ request(target); return; }
					hiddenWindows=0; position=target-1; visible=List.of();
					host.show(visible,group.count,position>=0,true); return;
				}
				hiddenWindows=0; position=target;
				boolean more=!tile.complete && counts.stream().mapToInt(Integer::intValue).sum()<group.count;
				if(more) cursors.add(tile.nextCursor);
				visible=tile.points;
				host.show(visible,group.count,position>0,more);
			}
			@Override public void onError(ErrorResponse error){
				if(!current()) return;
				int status=error instanceof MastodonErrorResponse e?e.httpStatus:0;
				finish(error,status==401 || status==403 || status==409);
			}
		}).exec(accountID);
	}
	private void finish(ErrorResponse error,boolean stale){
		if(closed) return;
		close(); host.dismiss(error,stale);
	}
	void close(){
		closed=true; main.removeCallbacksAndMessages(null);
		if(pending!=null) pending.cancel();
		pending=null; token=null; cursors.clear(); counts.clear(); named.clear(); visible=List.of();
	}
}
