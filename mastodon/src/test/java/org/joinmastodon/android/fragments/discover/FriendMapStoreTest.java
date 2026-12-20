package org.joinmastodon.android.fragments.discover;

import org.joinmastodon.android.model.map.FriendMapStore;
import org.joinmastodon.android.model.map.FriendMapStore.Batch;
import org.joinmastodon.android.model.map.FriendMapStore.Region;
import org.joinmastodon.android.model.map.FriendMapStore.Result;
import org.joinmastodon.android.model.map.MapModels;
import org.joinmastodon.android.model.map.MapSync;
import org.joinmastodon.android.ui.map.MapProvider.CameraState;
import org.junit.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;

import static org.junit.Assert.*;

public class FriendMapStoreTest{
	private final FriendMapStore store=new FriendMapStore();
	private final CameraState center=new CameraState(31.211,121.501,31.212,121.502,31.2115,121.5015,14,null);
	private final MapModels.Settings settings=new MapModels.Settings();
	public FriendMapStoreTest(){
		settings.settingsVersion=42; settings.babyVerified=true; settings.visibilityConfirmed=true;
		settings.consent=new MapModels.Consent(); settings.consent.accepted=true;
		settings.consent.acceptedVersion=settings.consent.version=MapModels.CONSENT_VERSION;
		store.remember(settings,center);
	}
	private static MapModels.Point point(String key,int id){
		String[] split=key.split("/"); double span=180.0/(1<<Integer.parseInt(split[0]));
		MapModels.Point p=new MapModels.Point(); p.id=Integer.toString(id); p.precisionLevel="1km";
		p.lat=(Integer.parseInt(split[2])+.5)*span-90; p.lng=(Integer.parseInt(split[1])+.5)*span-180;
		p.account=new MapModels.Account(); p.account.id=p.id; p.account.username="u"+id;
		return p;
	}
	private static MapSync.Reply response(Batch batch,int first,int count,String next){
		MapSync.Reply reply=new MapSync.Reply(); reply.settingsVersion=42; reply.validForMs=60_000; reply.tiles=new ArrayList<>();
		for(MapSync.TileRequest request:batch.query().tiles()){
			MapSync.Tile tile=new MapSync.Tile(); tile.key=request.key(); tile.token=request.token()==null?"opaque":request.token();
			tile.state=request.token()==null || "page".equals(batch.query().intent())?"replace":"unchanged";
			tile.points=new ArrayList<>();
			if("replace".equals(tile.state)) for(int i=0;i<count;i++) tile.points.add(point(tile.key,first++));
			tile.complete=next==null; tile.nextCursor=next; reply.tiles.add(tile);
		}
		return reply;
	}
	private Region prime(){
		Region area=store.region(center,100); assertEquals(1,area.keys().size());
		Batch first=store.begin(area,false,100); assertEquals("open",first.query().intent());
		assertEquals(Result.DONE,first.accept(response(first,1,2,null),100,200,1_000));
		return area;
	}
	@Test public void fullDensePageChainIsPublishedAtomicallyAndNeverClippedAt100Or300(){
		Region area=store.region(center,100); Batch batch=store.begin(area,false,100);
		for(int n=0;n<4;n++){
			assertFalse(store.frame(area,101).complete());
			assertTrue(store.frame(area,101).points().isEmpty());
			assertEquals(n==0?"open":"page",batch.query().intent());
			assertEquals(n==3?Result.DONE:Result.MORE,batch.accept(response(batch,n*250+1,250,n==3?null:"next"+n),100+n,101+n,2000+n));
		}
		assertEquals(1000,store.frame(area,1234).points().size()); assertTrue(store.frame(area,1234).complete());
		assertEquals(60_100,store.frame(area,1234).expires()); assertFalse(batch.current());
	}
	@Test public void repeatedViewsAreLocalAndAChangedRegionCanBeReplacedWithEmpty(){
		Region area=prime();
		for(int i=0;i<20;i++){
			assertSame(settings,store.resume(300+i)); assertNull(store.begin(area,false,300+i));
			assertEquals(2,store.frame(area,300+i).points().size());
		}
		Batch manual=store.begin(area,true,500); assertEquals("refresh",manual.query().intent());
		MapSync.Reply update=response(manual,0,0,null);update.tiles.get(0).state="replace";update.tiles.get(0).token="changed";
		assertEquals(Result.DONE,manual.accept(update,500,510,10_000));
		assertTrue(store.frame(area,520).complete());assertTrue(store.frame(area,520).points().isEmpty());
	}
	@Test public void renewalDoesNotFakeADataRefreshOrExtendBeyondTheServerLease(){
		Region area=prime(); assertNull(store.begin(area,false,50_099));
		Batch check=store.begin(area,false,50_100);assertEquals("check",check.query().intent());
		MapSync.Reply result=response(check,1,0,null); result.validForMs=5_000;
		assertEquals(Result.DONE,check.accept(result,50_100,54_000,100_000));
		assertEquals(1000,store.frame(area,54_000).updated()); assertEquals(55_100,store.frame(area,54_000).expires());
		assertNull(store.resume(55_100));assertTrue(store.frame(area,55_100).points().isEmpty());
	}
	@Test public void aHiddenOrExpiredViewerCannotRestoreTheCachedScreen(){
		Region area=prime(); settings.visibilityConfirmed=false; assertNull(store.resume(300));
		settings.visibilityConfirmed=true; settings.babyVerified=false; assertNull(store.resume(300));
		settings.babyVerified=true; settings.settingsVersion=43; assertNull(store.resume(300));
		store.remember(settings,center);assertFalse(store.frame(area,301).complete());
	}
	@Test public void crossingAnEdgeChecksExistingBlocksAndDownloadsOnlyMissingBlocks(){
		Region first=prime();String[] parts=first.keys().get(0).split("/");double step=180.0/(1<<first.level());
		double lng=(Integer.parseInt(parts[1])+1)*step-180;
		CameraState near=new CameraState(center.minLat(),lng-.003,center.maxLat(),lng+.003,center.centerLat(),lng,14,null);
		Region second=store.region(near,300);
		Batch extend=store.begin(second,false,300);assertEquals("extend",extend.query().intent());
		assertTrue(extend.query().tiles().stream().anyMatch(t->t.token()==null));
		assertTrue(extend.query().tiles().stream().anyMatch(t->"opaque".equals(t.token())));
		MapSync.Reply reply=response(extend,3,1,null);
		for(MapSync.Tile tile:reply.tiles) if("unchanged".equals(tile.state)) tile.state="invalidate";
		assertEquals(Result.INVALIDATED,extend.accept(reply,300,310,2000));
		assertTrue(store.frame(second,311).points().isEmpty());assertNull(store.resume(311));
	}
	@Test public void disjointCitiesReuseWithinTheLeaseAndNeverFetchAlongTheRoute(){
		Region first=prime(); CameraState far=new CameraState(20,102,20.005,102.005,20.002,102.002,15,null);
		Region second=store.region(far,300); assertEquals(second.keys(),second.expanded());
		assertTrue(java.util.Collections.disjoint(second.keys(),first.keys()));
		Batch next=store.begin(second,false,300);assertEquals(Result.DONE,next.accept(response(next,50,1,null),300,301,2000));
		assertNull(store.begin(store.region(center,305),false,305));
		store.trim(second); assertFalse(store.frame(first,306).complete());assertTrue(store.frame(second,306).complete());
	}
	@Test public void staleCallbacksAfterClearNeverRepublishOldData(){
		Region area=prime();Batch manual=store.begin(area,true,300);MapSync.Reply reply=response(manual,1,0,null);
		store.endSession();assertEquals(Result.STALE,manual.accept(reply,300,400,2_000));
		assertFalse(store.frame(area,500).complete());assertNull(store.camera()); assertTrue(store.firstEntry());assertFalse(store.firstEntry());
	}
	@Test public void invalidOrRepeatedPageCannotReplaceAValidSnapshot(){
		Region area=prime(); Batch manual=store.begin(area,true,300);
		MapSync.Reply initial=response(manual,1,0,null);MapSync.Tile tile=initial.tiles.get(0);
		tile.state="replace";tile.nextCursor="page2";tile.complete=false;tile.points.add(point(tile.key,3));
		assertEquals(Result.MORE,manual.accept(initial,300,301,1_010));
		assertEquals(Result.INVALID,manual.accept(response(manual,4,1,"page2"),302,303,1_020));
		assertEquals(2,store.frame(area,305).points().size());
		Batch other=store.begin(area,true,500);MapSync.Reply drift=response(other,1,0,null);drift.settingsVersion=41;
		assertEquals(Result.INVALID,other.accept(drift,500,501,2000));assertEquals(2,store.frame(area,501).points().size());
	}
	@Test public void duplicateAcrossPagesAndExpiredTransitFailClosed(){
		Region area=store.region(center,10); Batch batch=store.begin(area,false,10);
		assertEquals(Result.MORE,batch.accept(response(batch,10,2,"second"),10,12,200));
		assertEquals(Result.INVALID,batch.accept(response(batch,11,2,null),12,13,300));
		assertTrue(store.frame(area,14).points().isEmpty());
		batch=store.begin(area,false,20);MapSync.Reply late=response(batch,1,1,null);late.validForMs=5;
		assertEquals(Result.STALE,batch.accept(late,20,25,500));assertNull(store.resume(26));
	}
	@Test public void aNarrowViewportOnTheLatitudeBoundaryStillCoversBothSides(){
		Region crossing=store.region(new CameraState(31.201,121.501,31.202,121.502,31.2015,121.5015,14,null),10);
		assertEquals(List.of("12/6860/2757","12/6860/2758"),crossing.keys());
		Batch open=store.begin(crossing,false,10);
		assertEquals(Result.DONE,open.accept(response(open,1,3,null),10,11,100));
		assertEquals(6,store.frame(crossing,100).points().size());
	}
	@Test public void datelineAndPolesNeverWrapIntoAnUnrelatedCountry(){
		Region across=store.region(new CameraState(-.1,179.9,.1,-179.9,0,180,10,null),10);
		assertTrue(across.keys().size()<=16); int last=(2<<across.level())-1;
		for(String key:across.keys()) assertTrue(key.startsWith(across.level()+"/0/") || key.startsWith(across.level()+"/"+last+"/"));
		assertEquals(across.keys().size(),new HashSet<>(across.keys()).size());
		Region world=store.region(new CameraState(-90,-180,90,180,0,0,1,null),10);
		assertEquals(2,world.keys().size());
		assertNull(store.region(new CameraState(-91,0,30,1,0,0,1,null),10));
		assertNull(store.region(new CameraState(0,Double.NaN,30,1,0,0,1,null),10));
	}
	@Test public void aLateCompetingBatchCannotBeatAnAlreadyPublishedSnapshot(){
		Region area=store.region(center,10); Batch first=store.begin(area,false,10),second=store.begin(area,false,20);
		assertEquals(Result.DONE,second.accept(response(second,5,1,null),20,30,2000));
		assertEquals(Result.STALE,first.accept(response(first,1,1,null),10,40,3000));
		assertEquals("5",store.frame(area,50).points().get(0).id);
	}
}
