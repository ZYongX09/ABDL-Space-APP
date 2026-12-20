package org.joinmastodon.android.ui.map;

import android.content.Context;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;
import android.widget.FrameLayout;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import org.joinmastodon.android.model.map.MapModels;

abstract class AbstractMapProvider implements MapProvider{
	interface MarkerHandle{
		void position(double latitude,double longitude);
		void icon(Bitmap bitmap);
		default void selected(boolean selected){}
		void remove();
	}

	/** The descriptor may retain the supplied bitmap until it is replaced or removed. */
	private static final class MarkerState{
		final String token;
		final MarkerHandle handle;
		MapClusters.Group group;
		MapAvatarRenderer.Key avatar;
		Bitmap bitmap;
		boolean selected;
		long retryAt;
		int failures;
		MarkerState(String token,MarkerHandle handle,Bitmap bitmap){
			this.token=token; this.handle=handle; this.bitmap=bitmap;
		}
		void replace(Bitmap next){
			try{ handle.icon(next); }
			catch(RuntimeException error){ recycle(next); throw error; }
			recycle(bitmap); bitmap=next;
		}
		void select(boolean value){
			if(value!=selected){ handle.selected(value); selected=value; }
		}
	}

	protected final Context context;
	protected final FrameLayout container;
	protected final Handler main=new Handler(Looper.getMainLooper());
	protected Listener listener;
	protected CameraState requestedCamera;
	protected boolean ready,destroyed;
	private boolean resumed,failed,lowMemory;
	private Bundle savedState;
	private final MapAvatarRenderer avatars;
	private final Map<String,MarkerState> markers=new HashMap<>(),clicks=new HashMap<>();
	private long nextToken;
	private List<MapModels.Point> pendingPoints=List.of();
	private List<MapProjection.Placed> drawn=List.of();
	private MapProjection.Visible projected;
	private MapProjection.Envelope envelope;
	private int envelopeWidth,envelopeHeight;
	private boolean pointsComplete;
	private final Runnable loadTimeout=()->{ if(resumed && !ready) fail("map_load_timeout"); };
	private final MapSnapshotGate snapshotGate=new MapSnapshotGate();
	protected int contentTopInset,contentBottomInset;
	private String selectedPointId;
	private record FuzzState(String id,String account,boolean anonymous,double lat,double lng,String precision){
		static FuzzState of(MapModels.Point point){
			return new FuzzState(point.id,point.anonymous || point.account==null ? null : point.account.id,
					point.anonymous,point.lat,point.lng,point.precisionLevel);
		}
	}
	private FuzzState trackedFuzz;
	protected MapModels.Point fuzzPoint;

	@Override public void setContentInsets(int top,int bottom){
		top=Math.max(0,top); bottom=Math.max(0,bottom);
		if(top==contentTopInset && bottom==contentBottomInset) return;
		contentTopInset=top; contentBottomInset=bottom; applyContentInsets();
	}
	protected void applyContentInsets(){}
	@Override public void selectPoint(String id){
		if(destroyed || Objects.equals(selectedPointId,id)) return;
		MarkerState previous=selectedPointId==null ? null : markers.get("p:"+selectedPointId);
		MarkerState current=id==null ? null : markers.get("p:"+id);
		selectedPointId=id;
		if(previous!=null) previous.select(false);
		if(current!=null) current.select(true);
	}
	@Override public void showFuzzArea(MapModels.Point point){
		if(destroyed) return;
		// A separately supplied self location is not necessarily in the current list.
		trackedFuzz=point!=null && point.id!=null && (point.id.equals(selectedPointId) || find(drawn,point.id)!=null)
				? FuzzState.of(point) : null;
		fuzzPoint=point;
		try{ applyFuzzArea(); }catch(RuntimeException error){ conceal(); }
	}
	protected void applyFuzzArea(){}

	AbstractMapProvider(Context context){
		this.context=context;
		container=new FrameLayout(context);
		avatars=new MapAvatarRenderer(context);
	}

	@Override public View getView(){ return container; }
	@Override public boolean isReady(){ return ready && !destroyed && !failed; }
	@Override public void onCreate(Bundle state){ savedState=state; }
	@Override public void initialize(Listener listener){
		if(destroyed) return;
		this.listener=listener;
		try{ createMap(savedState); }catch(RuntimeException | LinkageError error){ fail("sdk_init_failed"); }
	}
	protected abstract void createMap(Bundle state);
	protected abstract void moveCamera(CameraState camera);
	protected abstract CameraState readCamera();
	protected abstract MapProjection.Viewport viewport();
	protected abstract int maxZoom();
	protected abstract MarkerHandle addMarker(String token,double latitude,double longitude,Bitmap icon);
	protected abstract void resumeMap();
	protected abstract void pauseMap();
	protected abstract void saveMap(Bundle state);
	protected abstract void destroyMap();

	protected final void loaded(){
		main.post(()->{
			if(destroyed || failed || ready) return;
			ready=true; main.removeCallbacks(loadTimeout); applyContentInsets(); applyFuzzArea();
			if(requestedCamera!=null) setCamera(requestedCamera);
			if(!pendingPoints.isEmpty()) render(pendingPoints);
			if(listener!=null) listener.onMapReady();
		});
	}
	protected final void cameraIdle(){
		main.post(()->{
			if(!isReady() || listener==null) return;
			invalidateProjection();
			try{ CameraState camera=readCamera(); if(camera!=null) listener.onCameraIdle(camera); }
			catch(RuntimeException error){ fail("camera_failed"); }
		});
	}
	protected final void cameraMoved(){
		main.post(()->{ invalidateProjection(); if(isReady() && listener!=null) listener.onCameraMove(); });
	}
	protected final void markerClicked(String token){
		if(!isReady() || listener==null) return;
		MarkerState state=clicks.get(token);
		if(state==null || state.group==null) return;
		MapClusters.Group group=state.group;
		if(group.single()) listener.onMarkerClick(group.members().get(0));
		else{
			CameraState camera=getCamera();
			listener.onClusterClick(group.members(),camera==null || group.expandList(camera.zoom(),maxZoom()));
		}
	}
	protected final void locationSelected(double lat,double lng){
		main.post(()->{ if(!destroyed && listener!=null) listener.onLocationSelected(lat,lng); });
	}
	protected final void fail(String code){
		main.post(()->{
			if(destroyed || failed) return;
			failed=true; main.removeCallbacks(loadTimeout);
			if(listener!=null) listener.onProviderError(code);
		});
	}
	private void conceal(){
		// If the vendor cannot remove a layer, never leave stale GPU pixels exposed.
		container.setVisibility(View.INVISIBLE); snapshotGate.reset(); fail("marker_failed");
	}

	@Override public void setCamera(CameraState camera){
		requestedCamera=camera; invalidateProjection();
		if(!isReady()) return;
		try{ moveCamera(camera); }catch(RuntimeException error){ fail("camera_failed"); }
	}
	@Override public CameraState getCamera(){
		if(!isReady()) return requestedCamera;
		try{ return readCamera(); }catch(RuntimeException error){ invalidateProjection(); return requestedCamera; }
	}
	private void invalidateProjection(){ envelope=null; projected=null; pointsComplete=false; }
	private MapProjection.Viewport currentViewport(){
		if(!isReady()) return null;
		try{ return viewport(); }catch(RuntimeException ignored){ return null; }
	}
	protected final CameraState cameraAt(MapCoordinateConverter.Coordinate center,int zoom){
		double lat=center.latitude(),lng=center.longitude();
		CameraState prior=requestedCamera;
		CameraState fallback=prior==null ? new CameraState(lat,lng,lat,lng,lat,lng,zoom,null)
				: new CameraState(prior.minLat(),prior.minLng(),prior.maxLat(),prior.maxLng(),lat,lng,zoom,prior.regionId());
		return sampleEnvelope(currentViewport(),fallback);
	}
	private CameraState sampleEnvelope(MapProjection.Viewport viewport,CameraState fallback){
		envelope=MapProjection.envelope(viewport,fallback);
		envelopeWidth=viewport==null ? 0 : viewport.width(); envelopeHeight=viewport==null ? 0 : viewport.height();
		return envelope.camera();
	}
	@Override public CameraState coverageCamera(CameraState camera){
		MapProjection.Viewport view=currentViewport();
		if(view!=null && envelope!=null && envelope.complete() && Objects.equals(camera,envelope.camera())
				&& view.width()==envelopeWidth && view.height()==envelopeHeight) return envelope.camera();
		return sampleEnvelope(view,camera);
	}
	@Override public boolean isProjectionComplete(){ return isReady() && envelope!=null && envelope.complete() && pointsComplete; }
	@Override public List<MapModels.Point> visiblePoints(List<MapModels.Point> candidates,CameraState camera){
		MapProjection.Viewport view=currentViewport();
		if(envelope==null || view==null || view.width()!=envelopeWidth || view.height()!=envelopeHeight) sampleEnvelope(view,camera);
		projected=MapProjection.visible(view,candidates,envelope); pointsComplete=projected.complete();
		return projected.points();
	}
	private boolean sameProjection(List<MapModels.Point> points){
		if(projected==null || points.size()!=projected.placed().size()) return false;
		int i=0;
		for(MapModels.Point point:points) if(point!=projected.placed().get(i++).point()) return false;
		return true;
	}
	@Override public void render(List<MapModels.Point> newPoints){
		if(destroyed || failed) return;
		if(newPoints==null) newPoints=List.of();
		if(!ready){ pendingPoints=new ArrayList<>(newPoints); return; }
		pendingPoints=List.of();
		// Fragment normally renders immediately after filtering. Reuse those exact pixels,
		// including when it copied the list; no second round of JNI per visible person.
		if(!sameProjection(newPoints)) visiblePoints(newPoints,envelope!=null ? envelope.camera() : requestedCamera);
		drawn=projected.placed(); projected=null;
		try{
			if(selectedPointId!=null && find(drawn,selectedPointId)==null) selectPoint(null);
			if(trackedFuzz!=null){
				MapModels.Point current=find(drawn,trackedFuzz.id);
				FuzzState next=current==null ? null : FuzzState.of(current);
				if(next==null || next.anonymous!=trackedFuzz.anonymous || !Objects.equals(next.account,trackedFuzz.account)){
					selectPoint(null); showFuzzArea(null);
				}else if(!next.equals(trackedFuzz)) showFuzzArea(current);
				else fuzzPoint=current;
			}
			drawGroups();
		}catch(RuntimeException error){ conceal(); }
	}
	private static MapModels.Point find(List<MapProjection.Placed> entries,String id){
		for(MapProjection.Placed entry:entries) if(entry.point().id.equals(id)) return entry.point();
		return null;
	}
	private void drawGroups(){
		List<MapClusters.Group> groups=MapClusters.group(drawn,avatars.diameter(),
				lowMemory ? MapClusters.LOW_MEMORY_TARGET : MapClusters.NORMAL_TARGET);
		Set<String> retained=new HashSet<>();
		for(MapClusters.Group group:groups) retained.add(group.key());
		// Retire first: not even a transient old+new frame may exceed the SDK limit.
		for(String key:new ArrayList<>(markers.keySet())) if(!retained.contains(key)) removeMarker(key);
		for(MapClusters.Group group:groups) bind(group);
	}
	private void bind(MapClusters.Group group){
		String key=group.key(); MarkerState state=markers.get(key);
		MapAvatarRenderer.Key avatar=group.single() ? MapAvatarRenderer.key(group.members().get(0)) : null;
		boolean changed=state==null || !Objects.equals(avatar,state.avatar) || group.members().size()!=state.group.members().size();
		if(changed){
			avatars.cancel(key);
			Bitmap icon=avatar==null ? avatars.cluster(group.members().size()) : avatars.draw(null,avatar.initial());
			if(state==null){
				String token=Long.toString(++nextToken);
				try{ state=new MarkerState(token,addMarker(token,group.latitude(),group.longitude(),icon),icon); }
				catch(RuntimeException error){ recycle(icon); throw error; }
				markers.put(key,state); clicks.put(token,state);
			}else state.replace(icon);
			state.avatar=avatar; state.failures=0; state.retryAt=0;
		}
		if(state.group!=null && (state.group.latitude()!=group.latitude() || state.group.longitude()!=group.longitude()))
			state.handle.position(group.latitude(),group.longitude());
		state.group=group;
		state.select(group.single() && group.members().get(0).id.equals(selectedPointId));
		if(avatar!=null && avatar.url()!=null && !lowMemory && (changed || state.retryAt!=0 && state.retryAt<=SystemClock.uptimeMillis()))
			loadPhoto(key,state,avatar);
	}
	private void loadPhoto(String key,MarkerState state,MapAvatarRenderer.Key avatar){
		state.retryAt=0;
		avatars.render(key,avatar,false,bitmap->{
			if(!isReady() || markers.get(key)!=state || !avatar.equals(state.avatar)){ recycle(bitmap); return; }
			try{ state.replace(bitmap); state.failures=0; }
			catch(RuntimeException error){ conceal(); }
		},()->{
			// Only a subsequent render retries. No timers or polling while stationary/offline.
			state.retryAt=SystemClock.uptimeMillis()+Math.min(60_000,2_000L<<Math.min(5,state.failures++));
		});
	}
	private static void recycle(Bitmap bitmap){ if(bitmap!=null && !bitmap.isRecycled()) bitmap.recycle(); }
	private void removeMarker(String key){
		MarkerState state=markers.remove(key); clicks.remove(state.token); avatars.cancel(key);
		try{ state.handle.remove(); }catch(RuntimeException error){ conceal(); }
		finally{ recycle(state.bitmap); }
	}
	@Override public void clear(){
		snapshotGate.reset(); invalidateProjection();
		selectedPointId=null; trackedFuzz=null; fuzzPoint=null; pendingPoints=List.of(); drawn=List.of();
		avatars.clear(); clicks.clear();
		try{ applyFuzzArea(); }catch(RuntimeException error){ conceal(); }
		for(String key:new ArrayList<>(markers.keySet())) removeMarker(key);
	}
	@Override public void onLowMemory(){
		if(destroyed || failed) return;
		snapshotGate.reset(); projected=null; avatars.clear();
		if(!resumed){ clear(); return; }
		lowMemory=true;
		// Reduce the active budget, release photo descriptors, keep all member references.
		for(MarkerState state:markers.values()) if(state.avatar!=null && state.avatar.url()!=null) state.avatar=null;
		try{ drawGroups(); }catch(RuntimeException error){ conceal(); }
	}
	@Override public void onResume(){
		if(destroyed || failed) return;
		resumed=true;
		try{ resumeMap(); }catch(RuntimeException | LinkageError error){ fail("sdk_resume_failed"); }
		if(lowMemory){
			lowMemory=false;
			for(MarkerState state:markers.values()) if(state.avatar!=null) state.retryAt=1;
		}
		main.removeCallbacks(loadTimeout);
		if(!ready) main.postDelayed(loadTimeout,30_000);
	}
	@Override public void onPause(){
		resumed=false; main.removeCallbacks(loadTimeout);
		if(destroyed) return;
		snapshotGate.reset(); projected=null;
		for(MarkerState state:markers.values()) if(avatars.pending(state.group.key())) state.retryAt=1;
		avatars.clear();
		try{ pauseMap(); }catch(RuntimeException error){ fail("sdk_pause_failed"); }
	}
	@Override public void onSaveInstanceState(Bundle state){ if(!destroyed && !failed) saveMap(state); }
	protected final long beginSnapshot(){ return snapshotGate.begin(); }
	protected final boolean finishSnapshot(long token){ return snapshotGate.finish(token); }
	@Override public void destroy(){
		if(destroyed) return;
		destroyed=true; ready=false; listener=null; main.removeCallbacksAndMessages(null);
		try{ clear(); }finally{ try{ destroyMap(); }finally{ container.removeAllViews(); } }
	}
}
