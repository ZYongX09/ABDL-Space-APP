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
			tile.complete=next==null; tile.nextCursor=next;
			if(batch.enhanced() && tile.complete && "page".equals(batch.query().intent())) tile.snapshotToken="snapshot_"+tile.token;
			reply.tiles.add(tile);
		}
		return reply;
	}
	private void enhanced(){
		settings.capabilities=new MapModels.Capabilities();
		settings.capabilities.mapSync=settings.capabilities.mapFeatures=1;
		store.remember(settings,center);
	}
	private static Region area(int level,String... keys){ return new Region(level,List.of(keys),List.of(keys)); }
	private static CameraState zoom(int level){
		double edge=270.0/(1<<level);
		return new CameraState(-edge/8,-edge/2,edge/8,edge/2,0,0,level+2,null);
	}
	private static MapModels.Point anonymous(String key,int n){
		MapModels.Point p=point(key,n);
		p.anonymous=true; p.id="anon-12ab34cd-5678-4a00-900a-bbccddeeff0"+n;
		p.account=new MapModels.Account(); p.account.displayName="附近用户";
		return p;
	}
	private static MapModels.Group group(String key,int count,boolean exact){
		String[] split=key.split("/"); int z=Integer.parseInt(split[0]),level=Math.min(z+2,12),scale=1<<(level-z);
		int x=Integer.parseInt(split[1])*scale,y=Integer.parseInt(split[2])*scale;
		double span=180.0/(1<<level);
		MapModels.Group group=new MapModels.Group(); group.key=level+"/"+x+"/"+y;
		group.lat=(y+(exact?.25:.5))*span-90; group.lng=(x+.5)*span-180;
		group.count=count; group.exact=exact;
		return group;
	}
	private static void overview(MapSync.Tile tile,String token,int count,boolean exact){
		tile.state="overview"; tile.token=token; tile.points=List.of();
		tile.groups=List.of(group(tile.key,count,exact));
	}
	private static MapSync.Reply patch(Batch batch,String token,MapModels.Point... points){
		MapSync.Reply reply=response(batch,1,0,null);
		MapSync.Tile t=reply.tiles.get(0); t.state="patch"; t.token=token; t.points=List.of(points);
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
	@Test public void onlyExplicitFeatureOneEnablesOverviewAndCapabilityChangesFenceCallbacks(){
		Region r=store.region(center,1);
		Batch legacy=store.begin(r,false,1);
		assertFalse(legacy.enhanced());
		MapSync.Reply refused=response(legacy,1,0,null); overview(refused.tiles.get(0),"agg",5000,false);
		assertEquals(Result.INVALID,legacy.accept(refused,1,2,3));
		settings.capabilities=new MapModels.Capabilities(); settings.capabilities.mapFeatures=2;
		store.remember(settings,center);
		Batch unsupported=store.begin(r,false,2); assertFalse(unsupported.enhanced());
		enhanced(); assertFalse(unsupported.current());
		Batch negotiated=store.begin(r,false,3); assertTrue(negotiated.enhanced());
		assertEquals(Result.DONE,negotiated.accept(refused,3,4,5));
		assertEquals(5000L,store.frame(r,4).population());
		settings.capabilities.mapFeatures=0; store.remember(settings,center);
		assertFalse(store.frame(r,5).complete()); assertEquals(0,store.usage().tiles());
		assertEquals("open",store.begin(r,false,5).query().intent());
		assertTrue(new FriendMapStore.Frame(List.of(),false,0,0,0).groups().isEmpty());
	}
	@Test public void overviewCanRefineEveryLevelToTwelveWithoutFabricatedPeople(){
		enhanced();
		for(int z=0;z<=12;z++){
			long now=100+z*10;
			Region r=store.region(zoom(z),now);
			assertEquals(z,r.level()); assertTrue(r.keys().size()<=MapSync.MAX_TILES);
			Batch b=store.begin(r,false,now); assertNotNull(b); assertTrue(b.enhanced());
			MapSync.Reply reply=response(b,1,0,null);
			for(MapSync.Tile tile:reply.tiles) overview(tile,"overview"+z,5001,z==12);
			assertEquals(Result.DONE,b.accept(reply,now,now+1,200+z));
			var frame=store.frame(r,now+2);
			assertTrue(frame.complete()); assertTrue(frame.points().isEmpty());
			assertEquals(5001L*r.keys().size(),frame.population());
			assertEquals(r.keys().size(),frame.groups().size());
			assertEquals(z==12,frame.groups().get(0).exact);
			assertTrue(frame.groups().get(0).key.startsWith(Math.min(12,z+2)+"/"));
			assertNull(store.begin(store.region(zoom(z),now+3),false,now+3));
			assertSame(frame,store.frame(r,now+4));
		}
		assertEquals(11,store.region(zoom(11),300).level());
		assertTrue(store.usage().tiles()<=FriendMapStore.MAX_TILES);
		assertEquals(0,store.usage().points());
	}
	@Test public void fullDetailBeatsOverviewAndManualRefreshOnlyRetiresItsOverlappingAncestors(){
		enhanced();
		Region coarse=area(0,"0/0/0","0/1/0");
		Batch initial=store.begin(coarse,false,1); MapSync.Reply reply=response(initial,1,0,null);
		for(MapSync.Tile t:reply.tiles) overview(t,"coarse",3500,false);
		assertEquals(Result.DONE,initial.accept(reply,1,2,3));
		Region detail=store.region(center,3); assertEquals(12,detail.level());
		Batch next=store.begin(detail,false,3); assertEquals(Result.DONE,next.accept(response(next,10,2,null),3,4,5));
		assertTrue(store.frame(coarse,4).complete());
		assertNull(store.begin(store.region(center,5),false,5));
		Batch refresh=store.begin(detail,true,6); MapSync.Reply update=response(refresh,1,0,null);
		update.tiles.get(0).state="replace"; update.tiles.get(0).token="changed";
		assertEquals(Result.DONE,refresh.accept(update,6,7,10));
		assertTrue(store.frame(detail,8).complete()); assertEquals(0,store.frame(detail,8).population());
		assertFalse(store.frame(coarse,8).complete());
		assertTrue(store.frame(area(0,"0/0/0"),8).complete()); assertFalse(store.frame(area(0,"0/1/0"),8).complete());
		assertEquals(2,store.usage().tiles());
	}
	@Test public void aNewCoveringReadCannotResurrectARetractedChildAtTheNextZoom(){
		enhanced();
		Region child=area(12,"12/4107/2059"),parent=area(9,"9/513/257"),far=area(12,"12/110/100");
		Batch first=store.begin(child,false,1);
		assertEquals(Result.DONE,first.accept(response(first,10,1,null),1,2,3));
		Batch other=store.begin(far,false,4);
		assertEquals(Result.DONE,other.accept(response(other,11,1,null),4,5,6));
		Batch wide=store.begin(parent,false,7);
		assertEquals(Result.DONE,wide.accept(response(wide,1,0,null),7,8,9));
		assertFalse(store.frame(child,10).complete()); assertEquals(0,store.frame(child,10).population());
		assertEquals(1,store.frame(far,10).population());
		Region zoomed=store.region(new CameraState(.5,.5,.501,.501,.5,.5,18,null),11);
		assertEquals(9,zoomed.level()); assertTrue(store.frame(zoomed,11).complete());
		assertEquals(0,store.frame(zoomed,11).population());
	}
	@Test public void aNewChildAlsoRetiresAnOlderAncestorWithIdentities(){
		enhanced(); Region parent=area(0,"0/1/0"),child=area(2,"2/6/2");
		Batch first=store.begin(parent,false,1);
		assertEquals(Result.DONE,first.accept(response(first,1,1,null),1,2,3));
		Batch second=store.begin(child,false,4);
		assertEquals(Result.DONE,second.accept(response(second,1,0,null),4,5,6));
		assertFalse(store.frame(parent,7).complete()); assertEquals(0,store.frame(parent,7).population());
		assertTrue(store.frame(child,7).complete());
	}
	@Test public void onlyTheLastPageCanCommitAnEnhancedBaseline(){
		enhanced(); Region r=area(6,"6/64/32");
		Batch batch=store.begin(r,false,1);
		assertEquals(Result.MORE,batch.accept(response(batch,1,2,"more"),1,2,3));
		var missing=response(batch,3,1,null); missing.tiles.get(0).snapshotToken=null;
		assertEquals(Result.INVALID,batch.accept(missing,2,3,4)); assertEquals(0,store.usage().tiles());
		batch=store.begin(r,false,4);
		assertEquals(Result.MORE,batch.accept(response(batch,1,2,"more"),4,5,6));
		assertEquals(Result.DONE,batch.accept(response(batch,3,1,null),5,6,7));
		var refresh=store.begin(r,true,7); assertEquals("snapshot_opaque",refresh.query().tiles().get(0).token());
		assertEquals(Result.INVALID,refresh.accept(patch(refresh,"opaque",point(r.keys().get(0),3)),7,8,9));
		assertEquals(3,store.frame(r,9).population());
	}
	@Test public void aCompleteCoarserDetailCanServeRepeatedCrossLevelMoves(){
		enhanced();
		Region coarse=store.region(zoom(0),1);
		Batch b=store.begin(coarse,false,1); assertEquals(Result.DONE,b.accept(response(b,1,2,null),1,2,3));
		for(int z=1;z<=12;z++){
			Region small=store.region(zoom(z),10+z);
			assertEquals(0,small.level()); assertNull(store.begin(small,false,10+z));
			assertTrue(store.frame(small,10+z).complete());
		}
	}
	@Test public void mixedOverviewAndDetailUseLongCountsAndCannotPatchEvenAnEmptyOverview(){
		enhanced(); Region r=area(1,"1/0/0","1/1/0","1/2/0");
		Batch b=store.begin(r,false,10); MapSync.Reply reply=response(b,1,1,null);
		overview(reply.tiles.get(0),"coarseA",Integer.MAX_VALUE,false);
		overview(reply.tiles.get(1),"coarseB",Integer.MAX_VALUE,true);
		assertEquals(Result.DONE,b.accept(reply,10,11,100));
		var mixed=store.frame(r,12); assertTrue(mixed.complete());
		assertEquals(1,mixed.points().size()); assertEquals(2,mixed.groups().size());
		assertEquals(2L*Integer.MAX_VALUE+1,mixed.population());
		Batch manual=store.begin(r,true,13);
		assertEquals(Result.INVALID,manual.accept(patch(manual,"notDetail"),13,14,200));
		assertSame(mixed,store.frame(r,15));
		manual=store.begin(r,true,16); MapSync.Reply empty=response(manual,1,0,null);
		MapSync.Tile tile=empty.tiles.get(0); tile.state="overview"; tile.token="empty"; tile.groups=List.of();
		assertEquals(Result.DONE,manual.accept(empty,16,17,200));
		manual=store.begin(r,true,18);
		assertEquals(Result.INVALID,manual.accept(patch(manual,"forged",point(r.keys().get(0),40)),18,19,300));
		assertEquals(1L+Integer.MAX_VALUE,store.frame(r,20).population());
	}
	@Test public void mixedPageSnapshotRenewalDoesNotExposeStagingOrExtendTheShortestLease(){
		enhanced(); Region r=area(0,"0/0/0","0/1/0");
		Batch open=store.begin(r,false,10); MapSync.Reply first=response(open,1,1,null);
		overview(first.tiles.get(0),"overview",8000,false);
		first.tiles.get(1).complete=false; first.tiles.get(1).nextCursor="next";
		assertEquals(Result.MORE,open.accept(first,10,11,100));
		assertEquals(0,store.frame(r,11).population()); assertEquals(0,store.usage().tiles());
		MapSync.Reply end=response(open,3,2,null); end.validForMs=5000;
		assertEquals(Result.DONE,open.accept(end,12,13,101));
		assertEquals(2,open.pages()); assertEquals(8003L,store.frame(r,13).population());
		assertEquals(5012,store.frame(r,13).expires());
		Batch check=store.begin(r,false,4500); assertEquals("check",check.query().intent());
		MapSync.Reply ok=response(check,1,0,null); ok.validForMs=3000;
		assertEquals(Result.DONE,check.accept(ok,4500,4600,888));
		assertEquals(100,store.frame(r,4600).updated()); assertEquals(8003,store.frame(r,4600).population());
		assertTrue(store.frame(r,7500).points().isEmpty()); assertTrue(store.frame(r,7500).groups().isEmpty());
	}
	@Test public void aPatchKeepsUnchangedReferencesOrderAnonymousKeysAndOtherCities(){
		enhanced();
		Region main=area(1,"1/0/0","1/1/0"),far=area(1,"1/3/1");
		Batch open=store.begin(main,false,10); MapSync.Reply reply=response(open,1,2,null);
		MapModels.Point anonymous=anonymous("1/0/0",1); reply.tiles.get(0).points.add(anonymous);
		MapModels.Point retained=reply.tiles.get(0).points.get(1),otherTile=reply.tiles.get(1).points.get(0);
		assertEquals(Result.DONE,open.accept(reply,10,11,100));
		Batch city=store.begin(far,false,12); assertEquals(Result.DONE,city.accept(response(city,80,1,null),12,13,150));
		var old=store.frame(main,14);
		Batch manual=store.begin(main,true,15);
		MapModels.Point updated=point("1/0/0",1),newcomer=point("1/0/0",90);
		updated.account.displayName="new";
		MapSync.Reply small=patch(manual,"delta1",updated,newcomer);
		java.util.Collections.reverse(small.tiles);
		assertEquals(Result.DONE,manual.accept(small,15,16,200));
		var current=store.frame(main,17); assertEquals(6,current.population());
		assertEquals(5,old.population()); assertNull(old.points().get(0).account.displayName);
		assertEquals(List.of(updated,retained,anonymous,newcomer,otherTile,old.points().get(4)),current.points());
		assertSame(anonymous,current.points().get(2)); assertSame(otherTile,current.points().get(4));
		assertTrue(store.frame(far,18).complete()); assertNull(store.begin(far,false,18));
		assertEquals(7,store.usage().points());
		Batch empty=store.begin(main,true,19); assertEquals("delta1",empty.query().tiles().get(0).token());
		assertEquals(Result.DONE,empty.accept(patch(empty,"delta2"),19,20,300));
		assertEquals(current.points(),store.frame(main,20).points()); assertEquals(300,store.frame(main,20).updated());
	}
	@Test public void patchIsBoundToCompleteNamedUnmovedDetailAndCannotReplayTokens(){
		enhanced(); Region r=prime(); String key=r.keys().get(0);
		Batch seed=store.begin(r,true,300);
		assertEquals(Result.DONE,seed.accept(patch(seed,"A",point(key,3)),300,301,1100));
		Batch second=store.begin(r,true,302);
		assertEquals(Result.DONE,second.accept(patch(second,"B"),302,303,1200));
		var baseline=store.frame(r,304);
		for(String token:List.of("B","A","opaque")){
			Batch replay=store.begin(r,true,310);
			assertEquals(Result.INVALID,replay.accept(patch(replay,token,point(key,4)),310,311,1300));
		}
		MapModels.Point moved=point(key,2); moved.lat+=.001;
		MapModels.Point lessPrecise=point(key,1); lessPrecise.precisionLevel="city";
		for(MapModels.Point bad:List.of(anonymous(key,1),point("12/0/0",4),moved,lessPrecise)){
			Batch attempt=store.begin(r,true,320);
			assertEquals(Result.INVALID,attempt.accept(patch(attempt,"new",bad),320,321,1400));
		}
		MapModels.Point[] tooMany=new MapModels.Point[17];
		for(int i=0;i<tooMany.length;i++) tooMany[i]=point(key,20+i);
		Batch excess=store.begin(r,true,330);
		assertEquals(Result.INVALID,excess.accept(patch(excess,"new",tooMany),330,331,1500));
		Batch renewal=store.begin(r,false,51_000);
		assertEquals(Result.INVALID,renewal.accept(patch(renewal,"new",point(key,5)),51_000,51_001,1600));
		assertSame(baseline,store.frame(r,51_002)); assertEquals(3,store.frame(r,51_002).population());
	}
	@Test public void patchCannotCollideWithAnUnchangedSiblingOrLeakBeforeAnotherTilesLastPage(){
		enhanced(); Region r=area(1,"1/0/0","1/1/0");
		Batch open=store.begin(r,false,1);
		assertEquals(Result.DONE,open.accept(response(open,1,1,null),1,2,3));
		Batch bad=store.begin(r,true,3);
		assertEquals(Result.INVALID,bad.accept(patch(bad,"overlap",point("1/0/0",2)),3,4,10));
		Batch mixed=store.begin(r,true,5);
		MapSync.Reply delta=patch(mixed,"added",point("1/0/0",3));
		MapSync.Tile sibling=delta.tiles.get(1); sibling.state="replace"; sibling.token="large";
		sibling.points.add(point(sibling.key,4)); sibling.complete=false; sibling.nextCursor="more";
		assertEquals(Result.MORE,mixed.accept(delta,5,6,11));
		assertEquals(2,store.frame(r,7).population()); assertEquals(2,store.usage().points());
		assertEquals(Result.INVALID,mixed.accept(response(mixed,3,1,null),8,9,12));
		assertEquals(2,store.frame(r,10).population());
		Batch retry=store.begin(r,true,11);
		assertEquals(Result.MORE,retry.accept(delta,11,12,15));
		assertEquals(Result.DONE,retry.accept(response(retry,5,1,null),13,14,16));
		assertEquals(4,store.frame(r,15).population());
	}
	@Test public void separateSafetyBatchesNeverDoubleCountAnAnonymousMoveEvenWithBothLeasesLive(){
		enhanced();
		Region a=area(1,"1/0/0"),b=area(1,"1/1/0"),both=area(1,"1/0/0","1/1/0");
		int suffix=1;
		for(Region one:List.of(a,b)){
			Batch open=store.begin(one,false,10*suffix);
			MapSync.Reply reply=response(open,1,0,null); MapSync.Tile t=reply.tiles.get(0);
			t.points.add(anonymous(t.key,suffix)); t.token="lease"+suffix;
			assertEquals(Result.DONE,open.accept(reply,10*suffix,10*suffix+1,100*suffix)); suffix++;
		}
		var partial=store.frame(both,30);
		assertFalse(partial.complete()); assertEquals(1,partial.population());
		assertEquals(anonymous("1/1/0",2).id,partial.points().get(0).id);
		Batch check=store.begin(both,false,31); assertEquals("check",check.query().intent());
		assertEquals(2,check.query().tiles().size());
		MapSync.Reply reset=response(check,1,0,null); reset.tiles.get(0).state="invalidate"; reset.validForMs=1;
		assertEquals(Result.INVALIDATED,check.accept(reset,31,32,900));
		assertEquals(0L,store.frame(both,32).population()); assertEquals(0,store.usage().tiles());
		Batch next=store.begin(both,false,33); assertEquals("open",next.query().intent());
	}
	@Test public void independentDetailAndOverviewRequireOneSharedValidationBeforeTheyCanBeCombined(){
		enhanced();
		Region a=area(1,"1/0/0"),b=area(1,"1/1/0"),both=area(1,"1/0/0","1/1/0");
		Batch first=store.begin(a,false,1); assertEquals(Result.DONE,first.accept(response(first,1,3,null),1,2,10));
		Batch second=store.begin(b,false,3); MapSync.Reply reply=response(second,1,0,null);
		overview(reply.tiles.get(0),"big",10000,false); assertEquals(Result.DONE,second.accept(reply,3,4,20));
		assertFalse(store.frame(both,5).complete()); assertTrue(store.frame(both,5).points().isEmpty());
		Batch check=store.begin(both,false,6); assertEquals("check",check.query().intent());
		assertEquals(Result.DONE,check.accept(response(check,1,0,null),6,7,30));
		assertTrue(store.frame(both,8).complete()); assertEquals(10003,store.frame(both,8).population());
		assertEquals(10,store.frame(both,8).updated()); assertNull(store.begin(both,false,9));
	}
	@Test public void expiredDataNeverRendersOrResumesAndUnchangedDoesNotRenewTokenAge(){
		enhanced(); Region r=prime();
		store.expire(60_100); assertNull(store.resume(60_100));
		assertTrue(store.frame(r,60_101).points().isEmpty()); assertFalse(store.frame(r,60_102).complete());
		Batch check=store.begin(r,false,60_200); assertEquals("check",check.query().intent());
		assertEquals("opaque",check.query().tiles().get(0).token());
		assertEquals(Result.DONE,check.accept(response(check,1,0,null),60_200,60_300,9999));
		assertEquals(2,store.frame(r,60_301).population()); assertEquals(1000,store.frame(r,60_301).updated());
		assertSame(settings,store.resume(60_302));
		store.expire(1_800_100); assertEquals(0,store.usage().tiles());
		Batch open=store.begin(r,false,1_800_100); assertEquals("open",open.query().intent());
		assertNull(open.query().tiles().get(0).token());
	}
	@Test public void aNewBatchAlsoFencesAnOlderReplyWhichArrivesFirstAndGateLossCannotBeUndone(){
		Region r=prime(); Batch older=store.begin(r,true,300),newer=store.begin(r,true,301);
		assertFalse(older.current());
		assertEquals(Result.STALE,older.accept(response(older,1,0,null),300,302,1100));
		settings.babyVerified=false; assertTrue(store.frame(r,303).points().isEmpty());
		settings.babyVerified=true;
		assertEquals(Result.STALE,newer.accept(response(newer,1,0,null),301,304,1200));
		assertNull(store.resume(305)); assertEquals(0,store.usage().tiles());
		store.remember(settings,center); assertEquals("open",store.begin(r,false,310).query().intent());
	}
	@Test public void panLookAheadWrapsAtTheDatelineAndTrimCancelsInFlightWorkWithoutLosingSettings(){
		enhanced();
		CameraState west=new CameraState(10.001,179.990,10.002,179.991,10.0015,179.9905,16,null);
		CameraState edge=new CameraState(10.001,179.999,10.002,-179.999,10.0015,180,16,null);
		CameraState east=new CameraState(10.001,-179.950,10.002,-179.949,10.0015,-179.9495,16,null);
		Region a=store.region(west,1); assertEquals(1,a.keys().size());
		Batch first=store.begin(a,false,1); assertEquals(Result.DONE,first.accept(response(first,1,1,null),1,2,3));
		Region crossing=store.region(edge,3); assertEquals(2,crossing.keys().size());
		assertTrue(crossing.expanded().size()>crossing.keys().size());
		assertTrue(crossing.expanded().size()<=MapSync.MAX_TILES);
		Batch more=store.begin(crossing,false,3); assertEquals("extend",more.query().intent());
		assertEquals(Result.DONE,more.accept(response(more,10,1,null),3,4,5));
		assertNull(store.begin(store.region(east,5),false,5));
		Batch pending=store.begin(crossing,true,6);
		store.trim(a,7);
		assertEquals(Result.STALE,pending.accept(response(pending,1,0,null),6,8,9));
		assertEquals(1,store.usage().tiles()); assertTrue(store.frame(a,9).complete());
		Region low=store.region(edge,10); assertEquals(low.keys(),low.expanded());
		Batch suppressed=store.begin(crossing,false,10); assertEquals(2,suppressed.query().tiles().size());
		store.trim(null,11); assertEquals(0,store.usage().tiles());
		Batch restart=store.begin(a,false,12); assertEquals(42,restart.version()); assertTrue(restart.enhanced());
		assertEquals(Result.DONE,restart.accept(response(restart,1,1,null),12,13,14));
		assertTrue(store.region(edge,60_011).expanded().size()>2);
	}
	@Test public void exactDateLineEndpointsAndNearZeroRoundingUseBothBoundaryCells(){
		Region crossing=store.region(new CameraState(-90,180,-90,-180,-90,180,20,null),1);
		assertEquals(List.of("12/8191/0","12/0/0"),crossing.keys());
		Region pole=store.region(new CameraState(90,180,90,180,90,180,20,null),1);
		assertEquals(List.of("12/8191/4095"),pole.keys());
		Region seam=store.region(new CameraState(-Double.MIN_VALUE,-Double.MIN_VALUE,0,0,0,0,16,null),1);
		assertEquals(List.of("12/4095/2047","12/4096/2047","12/4095/2048","12/4096/2048"),seam.keys());
	}
	@Test public void adjacentPansAreBoundedAndDoNotIssueAnotherReadForEveryCell(){
		enhanced(); int reads=0;
		double span=180.0/(1<<12);
		for(int i=0;i<120;i++){
			double x=span*(i+.5); long time=100+i*100;
			CameraState view=new CameraState(10.001,x-.001,10.002,x+.001,10.0015,x,14,null);
			Region r=store.region(view,time);
			assertTrue(r.expanded().size()<=r.keys().size()+6);
			Batch b=store.begin(r,false,time);
			if(b!=null){
				reads++; assertTrue(b.query().tiles().size()<=MapSync.MAX_TILES);
				assertEquals(Result.DONE,b.accept(response(b,100*i+1,1,null),time,time+1,time));
			}
			assertTrue(store.frame(r,time+2).complete()); assertEquals(1,store.frame(r,time+2).population());
			assertTrue(store.usage().tiles()<=FriendMapStore.MAX_TILES);
		}
		assertTrue(reads<=61); assertEquals(FriendMapStore.MAX_TILES,store.usage().tiles());
	}
	@Test public void completeSetsOf4096FitAndAnExtraPersonOrAnOversizedProfileDoesNotPublish(){
		Region r=store.region(center,1); Batch batch=store.begin(r,false,1);
		for(int page=0;page<16;page++){
			MapSync.Reply reply=response(batch,1+page*256,256,page==15?null:"next"+page);
			assertEquals(page==15?Result.DONE:Result.MORE,batch.accept(reply,1+page,2+page,10));
		}
		assertEquals(4096,store.frame(r,20).population()); assertEquals(4096,store.usage().points());
		assertTrue(store.usage().bytes()<=FriendMapStore.MAX_BYTES);
		Batch replacement=store.begin(r,true,21);
		for(int page=0;page<17;page++){
			MapSync.Reply reply=response(replacement,1+page*256,page==16?1:256,page==16?null:"p"+page);
			if(page==0){
				MapSync.Tile tile=reply.tiles.get(0); tile.state="replace"; tile.token="large";
				for(int i=1;i<=256;i++) tile.points.add(point(tile.key,i));
			}
			assertEquals(page==16?Result.LIMIT:Result.MORE,replacement.accept(reply,21+page,22+page,100));
		}
		assertEquals(4096,store.frame(r,40).population()); assertEquals(10,store.frame(r,40).updated());
		Batch huge=store.begin(r,true,41); MapSync.Reply data=response(huge,1,0,null);
		MapSync.Tile t=data.tiles.get(0); t.state="replace"; t.token="larger";
		MapModels.Point p=point(t.key,90); p.account.avatar="a".repeat(FriendMapStore.MAX_BYTES/2); t.points.add(p);
		assertEquals(Result.LIMIT,huge.accept(data,41,42,200));
		assertEquals(4096,store.frame(r,43).population()); assertTrue(store.usage().bytes()<=FriendMapStore.MAX_BYTES);
	}
	@Test public void pageBudgetIncludesFirstReplyAndDoesNotAcceptEmptyEndlessChains(){
		Region r=store.region(center,1); Batch batch=store.begin(r,false,1);
		for(int i=1;i<=FriendMapStore.MAX_PAGES;i++){
			Result expected=i==FriendMapStore.MAX_PAGES?Result.LIMIT:Result.MORE;
			assertEquals(expected,batch.accept(response(batch,1,0,"cursor"+i),i,i+1,100));
		}
		assertEquals(FriendMapStore.MAX_PAGES,batch.pages()); assertFalse(batch.current());
		assertFalse(store.frame(r,40).complete()); assertEquals(0,store.usage().tiles());
	}
	@Test public void denseExtensionGetsOneUnpaddedOverviewFallbackWithinTheSameDeadline(){
		enhanced(); Region a=area(1,"1/0/0"),both=area(1,"1/0/0","1/1/0");
		Batch open=store.begin(a,false,1);
		for(int page=0;page<12;page++){
			assertEquals(page==11?Result.DONE:Result.MORE,open.accept(response(open,1+page*256,256,page==11?null:"x"+page),1+page,2+page,10));
		}
		Batch mixed=store.begin(both,false,20); assertEquals("extend",mixed.query().intent());
		for(int i=0;i<5;i++){
			MapSync.Reply slice=response(mixed,4000+i*256,256,"n"+i);
			if(i==0){
				slice.tiles.get(0).complete=true; slice.tiles.get(0).nextCursor=null;
				slice.tiles.get(1).token="pages";
			}
			assertEquals(Result.MORE,mixed.accept(slice,20+i,21+i,50));
		}
		assertEquals("open",mixed.query().intent()); assertEquals(2,mixed.query().tiles().size());
		assertEquals(3072,store.frame(both,26).population()); assertFalse(store.frame(both,26).complete());
		MapSync.Reply fallback=response(mixed,1,0,null);
		for(MapSync.Tile t:fallback.tiles) overview(t,"overview",9000,false);
		assertEquals(Result.DONE,mixed.accept(fallback,27,28,100));
		assertEquals(6,mixed.pages()); assertEquals(60_020,store.frame(both,29).expires());
		assertEquals(18000L,store.frame(both,29).population()); assertEquals(0,store.usage().points());
	}
	@Test public void aLateCompetingBatchCannotBeatAnAlreadyPublishedSnapshot(){
		Region area=store.region(center,10); Batch first=store.begin(area,false,10),second=store.begin(area,false,20);
		assertEquals(Result.DONE,second.accept(response(second,5,1,null),20,30,2000));
		assertEquals(Result.STALE,first.accept(response(first,1,1,null),10,40,3000));
		assertEquals("5",store.frame(area,50).points().get(0).id);
	}
}
