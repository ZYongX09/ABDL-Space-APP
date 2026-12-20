package org.joinmastodon.android.ui.map;

import android.graphics.Bitmap;
import android.os.Bundle;

import org.joinmastodon.android.CompatibilityTestApplication;
import org.joinmastodon.android.model.map.MapModels;
import org.joinmastodon.android.ui.map.MapCoordinateConverter.Coordinate;
import org.joinmastodon.android.ui.map.MapProjection.Pixel;
import org.joinmastodon.android.ui.map.MapProvider.CameraState;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowLooper;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=35,qualifiers="mdpi",application=CompatibilityTestApplication.class)
public class MapProviderRenderTest{
	private static final CameraState CAMERA=new CameraState(0,0,50,100,25,50,10,null);
	private Provider provider;
	private final Clicks clicks=new Clicks();
	private static final class Clicks implements MapProvider.Listener{
		int singles,groups; boolean expand; List<MapModels.Point> members; MapModels.Point selected;
		final List<MapModels.Group> opened=new ArrayList<>();
		public void onOverviewClick(MapModels.Group group){ opened.add(group); }
		public void onOverviewClusterClick(List<MapModels.Group> groups){ opened.addAll(groups); }
		public void onCameraIdle(CameraState camera){}
		public void onMarkerClick(MapModels.Point point){ singles++; selected=point; }
		public void onClusterClick(List<MapModels.Point> group,boolean expandList){ groups++; members=group; expand=expandList; }
		public void onProviderError(String code){ fail(code); }
	}
	private static final class Provider extends AbstractMapProvider{
		int created,removed,positions,icons,peak,projections,zoom=10;
		MapModels.Point circle;
		final Map<String,Bitmap> live=new LinkedHashMap<>();
		Provider(){ super(RuntimeEnvironment.getApplication()); }
		@Override protected void createMap(Bundle state){ loaded(); }
		@Override protected void moveCamera(CameraState state){ zoom=state.zoom(); }
		@Override protected CameraState readCamera(){ return cameraAt(new Coordinate(25,50),zoom); }
		@Override protected int maxZoom(){ return 20; }
		@Override protected MapProjection.Viewport viewport(){
			return new MapProjection.Viewport(10000,5000,(lat,lng)->{
				projections++;
				return lat<0 ? null : new Pixel((int)(lng*100),(int)(lat*100));
			},(x,y)->new Coordinate(y*.01,x*.01));
		}
		@Override protected MarkerHandle addMarker(String token,double latitude,double longitude,Bitmap icon){
			assertFalse(icon.isRecycled()); assertNull(live.put(token,icon)); created++; peak=Math.max(peak,live.size());
			return new MarkerHandle(){
				@Override public void position(double lat,double lng){ positions++; }
				@Override public void icon(Bitmap bitmap){ assertFalse(bitmap.isRecycled()); live.put(token,bitmap); icons++; }
				@Override public void remove(){ assertNotNull(live.remove(token)); removed++; }
			};
		}
		@Override protected void applyFuzzArea(){ circle=fuzzPoint; }
		@Override protected void resumeMap(){}
		@Override protected void pauseMap(){}
		@Override protected void saveMap(Bundle state){}
		@Override protected void destroyMap(){}
	}
	@Before public void setup(){
		provider=new Provider(); provider.initialize(clicks); provider.onResume(); ShadowLooper.idleMainLooper(); assertTrue(provider.isReady());
	}
	private MapModels.Point point(int id,double lat,double lng){
		MapModels.Point p=new MapModels.Point(); p.id="id-"+id; p.lat=lat; p.lng=lng;
		p.account=new MapModels.Account(); p.account.id=p.id; p.account.displayName="Person "+id;
		return p;
	}
	private void show(List<MapModels.Point> points){
		CameraState area=provider.coverageCamera(provider.getCamera());
		var visible=provider.visiblePoints(points,area); int projections=provider.projections;
		provider.renderSafe(new ArrayList<>(visible)); assertEquals(projections,provider.projections);
	}
	@Test public void unchangedObjectsSkipAllSdkMutationsButClicksUseOnlyTheCurrentSnapshot(){
		var initial=point(1,20,30); show(List.of(initial));
		String token=provider.live.keySet().iterator().next(); Bitmap old=provider.live.get(token);
		var replacement=point(1,20,30); show(List.of(replacement));
		assertEquals(1,provider.created); assertEquals(0,provider.positions); assertEquals(0,provider.icons);
		provider.markerClicked(token); assertSame(replacement,clicks.selected);
		replacement.lng=32; show(List.of(replacement)); assertEquals(1,provider.positions); assertEquals(0,provider.icons);
		provider.selectPoint(replacement.id); provider.showFuzzArea(replacement); assertSame(replacement,provider.circle);
		replacement.anonymous=true; show(List.of(replacement));
		assertNull(provider.circle); assertEquals(1,provider.icons); assertTrue(old.isRecycled());
		Bitmap current=provider.live.get(token); provider.clear(); assertTrue(current.isRecycled());
		show(List.of(initial)); provider.markerClicked(token); assertEquals("Old marker cannot select a replacement",1,clicks.singles);
		provider.destroy(); assertTrue(provider.live.isEmpty());
	}
	@Test public void clustersReuseGlyphWithFreshMembersAndFailClosedOnProjectionLoss(){
		var a=point(1,10,10); var b=point(2,10,10); show(List.of(a,b));
		assertEquals(1,provider.projections); assertTrue(provider.isProjectionComplete());
		String token=provider.live.keySet().iterator().next(); provider.markerClicked(token);
		assertTrue(clicks.expand); assertSame(a,clicks.members.get(0)); assertSame(b,clicks.members.get(1));
		var c=point(3,10,10.02); show(List.of(a,c)); provider.markerClicked(token);
		assertFalse(clicks.expand); assertEquals(0,provider.icons); assertEquals(1,provider.created);
		assertTrue(clicks.members.contains(c)); assertFalse(clicks.members.contains(b));
		provider.zoom=20; provider.markerClicked(token); assertTrue(clicks.expand);
		show(List.of(a,c,point(4,-1,0))); assertFalse(provider.isProjectionComplete());
		show(List.of(a,c)); assertTrue(provider.isProjectionComplete());
		provider.selectPoint(c.id); provider.showFuzzArea(c); show(List.of(a));
		assertNull(provider.circle); provider.markerClicked(token); assertEquals(3,clicks.groups);
		provider.destroy();
	}
	private MapModels.Group area(int x,int y,int count){
		var group=new MapModels.Group(); group.key="12/"+x+"/"+y;
		group.lat=(y+.5)*180/4096-90; group.lng=(x+.5)*180/4096-180; group.count=count; group.exact=true; return group;
	}
	@Test public void onePersonGroupNeverBecomesAPersonAndLayoutChangesRevokeClicksSnapshotsAndSelection(){
		var group=area(4320,2260,1); var person=point(1,group.lat,group.lng);
		show(List.of(person)); provider.selectPoint(person.id); provider.showFuzzArea(person);
		String old=provider.live.keySet().iterator().next(); Bitmap photo=provider.live.get(old);
		long ticket=provider.beginSnapshot();
		var one=provider.renderOverview(List.of(),List.of(group),CAMERA);
		assertEquals(1,one.people()); assertEquals(List.of(group),one.groups()); assertTrue(one.exact());
		assertNull(provider.circle); assertTrue(photo.isRecycled()); assertFalse(provider.finishSnapshot(ticket));
		provider.markerClicked(old); assertEquals(0,clicks.singles);
		String key=provider.live.keySet().iterator().next(); provider.markerClicked(key);
		assertSame(group,clicks.opened.get(0)); assertEquals(0,clicks.singles); assertEquals(0,clicks.groups);
		var replacement=area(4320,2260,Integer.MAX_VALUE);
		var mixed=provider.renderOverview(List.of(person),List.of(replacement),CAMERA);
		assertEquals(2_147_483_648L,mixed.people()); assertEquals(1,provider.live.size()); assertEquals(1,provider.icons);
		provider.markerClicked(key); assertSame(replacement,clicks.opened.get(1)); assertEquals(0,clicks.singles);
		show(List.of(person)); provider.markerClicked(key); assertEquals(2,clicks.opened.size());
		provider.markerClicked(provider.live.keySet().iterator().next()); assertSame(person,clicks.selected);
		provider.destroy();
	}
	@Test public void overviewBudgetSurvivesMemoryPressureAndUnavailableCentersCannotProveZero(){
		List<MapModels.Group> areas=new ArrayList<>();
		for(int i=0;i<256;i++) areas.add(area(4200+i%16*40,2200+i/16*40,1000));
		var overview=provider.renderOverview(List.of(),areas,CAMERA);
		assertEquals(256000,overview.people()); assertTrue(overview.exact()); assertTrue(provider.isProjectionComplete());
		assertTrue(provider.peak<=MapClusters.NORMAL_TARGET); assertEquals(256,provider.projections);
		provider.onLowMemory(); assertTrue(provider.live.size()<=MapClusters.LOW_MEMORY_TARGET);
		for(String key:provider.live.keySet()) provider.markerClicked(key);
		assertEquals(256,clicks.opened.size()); assertTrue(clicks.opened.containsAll(areas));
		assertEquals(0,clicks.groups); assertEquals(0,clicks.singles);
		var unknown=provider.renderOverview(List.of(),List.of(area(4200,2000,100)),CAMERA);
		assertTrue(provider.live.isEmpty()); assertFalse(unknown.exact()); assertFalse(provider.isProjectionComplete());
		provider.onPause(); provider.onLowMemory(); provider.onResume(); assertTrue(provider.live.isEmpty()); provider.destroy();
	}
	@Test public void memoryPressureKeepsEveryMemberAndClearInvalidatesSnapshotAndCircle(){
		List<MapModels.Point> candidates=new ArrayList<>();
		for(int i=0;i<1000;i++) candidates.add(point(i,1+i/80,1+i%80));
		show(candidates); assertTrue(provider.peak<=MapClusters.MAX_MARKERS);
		long snapshot=provider.beginSnapshot(); assertTrue(snapshot!=0);
		provider.onLowMemory(); assertFalse(provider.finishSnapshot(snapshot));
		assertTrue(provider.live.size()<=MapClusters.LOW_MEMORY_TARGET);
		int weight=0;
		for(String token:provider.live.keySet()){
			clicks.members=null; provider.markerClicked(token); weight+=clicks.members==null ? 1 : clicks.members.size();
		}
		assertEquals(1000,weight);
		var self=point(5000,45,60); provider.showFuzzArea(self); assertSame(self,provider.circle);
		snapshot=provider.beginSnapshot(); provider.clear(); assertNull(provider.circle); assertFalse(provider.finishSnapshot(snapshot));
		assertEquals(provider.created,provider.removed); assertTrue(provider.live.isEmpty()); provider.destroy();
	}
}
