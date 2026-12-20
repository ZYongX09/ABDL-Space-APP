package org.joinmastodon.android.ui.map;

import org.joinmastodon.android.model.map.MapModels;
import org.joinmastodon.android.ui.map.MapCoordinateConverter.Coordinate;
import org.joinmastodon.android.ui.map.MapProjection.Pixel;
import org.joinmastodon.android.ui.map.MapProjection.Viewport;
import org.joinmastodon.android.ui.map.MapProvider.CameraState;
import org.junit.Test;

import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.Assert.*;

public class MapProjectionTest{
	private static final CameraState CAMERA=new CameraState(-10,-10,10,10,0,0,12,"area");
	private static MapModels.Point point(String id,double lat,double lng){
		MapModels.Point p=new MapModels.Point(); p.id=id; p.lat=lat; p.lng=lng; return p;
	}
	private static final MapProvider FALLBACK=new MapProvider(){
		public android.view.View getView(){ return null; }
		public void initialize(Listener listener){}
		public CameraState getCamera(){ return CAMERA; }
		public void setCamera(CameraState c){}
		public void render(List<MapModels.Point> points){}
		public void clear(){}
		public void destroy(){}
	};

	@Test public void defaultProviderDoesNotCountCoordinatesProfilesOrDuplicatePagesAsPeople(){
		MapModels.Point a=point("a",0,0),reissued=point("a2",1,1),anonymous=point("x",0,0),another=point("y",0,0);
		a.account=new MapModels.Account(); a.account.id="self"; reissued.account=a.account;
		anonymous.anonymous=another.anonymous=true; anonymous.account=another.account=a.account;
		MapModels.Point corner=point("corner",10,-10);
		var input=Arrays.asList(null,point("",0,0),point("outside",-15,0),point("bad",Double.NaN,1),
				point("a",60,0),a,corner,point("a",2,2),reissued,anonymous,anonymous,another);
		assertSame(CAMERA,FALLBACK.coverageCamera(CAMERA)); assertTrue(FALLBACK.isProjectionComplete());
		assertEquals(List.of(a,corner,anonymous,another),FALLBACK.visiblePoints(input,CAMERA));
		assertTrue(FALLBACK.visiblePoints(input,null).isEmpty());
		assertTrue(FALLBACK.visiblePoints(null,CAMERA).isEmpty());
	}

	@Test public void dateLineUsesNarrowWrappedEnvelopeAndOriginalCameraMetadata(){
		CameraState across=new CameraState(-1,178,1,-178,0,180,14,"region");
		var west=point("west",0,179); var east=point("east",0,-179);
		var group=List.of(west,point("middle",0,15),east);
		assertEquals(List.of(west,east),FALLBACK.visiblePoints(group,across));
		Viewport view=new Viewport(400,200,(lat,lng)->null,(x,y)->new Coordinate(1-y*.01,x<=200 ? 178+x*.01 : -182+x*.01));
		var envelope=MapProjection.envelope(view,across);
		assertTrue(envelope.complete());
		assertTrue(envelope.camera().minLng()>177); assertTrue(envelope.camera().maxLng()< -177);
		assertEquals(across.regionId(),envelope.camera().regionId()); assertEquals(across.zoom(),envelope.camera().zoom());
		assertEquals(List.of(west,east),FALLBACK.visiblePoints(group,envelope.camera()));
	}

	@Test public void tiltedFootprintSamplesFourCornersAndEdgesThenExcludesOutsideCenters(){
		Set<Pixel> samples=new HashSet<>();
		Viewport view=new Viewport(100,100,(lat,lng)->new Pixel((int)(50+(lat+lng)*5),(int)(50+(lng-lat)*5)),(x,y)->{
			samples.add(new Pixel(x,y));
			if(x==50 && y==0) return new Coordinate(13,0);
			return new Coordinate((x-y)*.1,(x+y-100)*.1);
		});
		var envelope=MapProjection.envelope(view,CAMERA);
		assertTrue(envelope.complete());
		assertTrue(samples.containsAll(List.of(new Pixel(0,0),new Pixel(100,0),new Pixel(100,100),new Pixel(0,100))));
		assertTrue(envelope.camera().maxLat()>=13);
		var inside=point("in",0,0); var corner=point("corner",0,-10); var outside=point("out",9,9);
		var candidates=List.of(inside,corner,outside,point("right",0,10),point("bottom",-10,0));
		assertEquals(5,MapProjection.inBounds(candidates,envelope.camera()).size());
		var result=MapProjection.visible(view,candidates);
		assertTrue(result.complete()); assertEquals(List.of(inside,corner),result.points());
		assertSame(inside,result.placed().get(0).point());
	}

	@Test public void denseCachedPartitionsCullOnlyFarCandidatesBeforeTheSdkCall(){
		int[] calls={0};
		Viewport view=new Viewport(100,100,(lat,lng)->{
			calls[0]++; return new Pixel((int)(lng*100),(int)(lat*100));
		},(x,y)->new Coordinate(y*.01,x*.01));
		var envelope=MapProjection.envelope(view,new CameraState(0,0,1,1,.5,.5,14,null));
		List<MapModels.Point> all=new java.util.ArrayList<>();
		for(int i=0;i<1000;i++) all.add(point("off"+i,5+i*.01,6));
		var center=point("center",.5,.5); all.add(center); all.add(point("edge",.5,1.01));
		var visible=MapProjection.visible(view,all,envelope);
		assertTrue(visible.complete()); assertEquals(List.of(center),visible.points()); assertEquals(2,calls[0]);
		all.add(point("invalid",Double.NaN,0)); assertFalse(MapProjection.visible(view,all,envelope).complete());
	}

	private static MapModels.Group group(String key,double lat,double lng,boolean exact){
		MapModels.Group group=new MapModels.Group(); group.key=key; group.lat=lat; group.lng=lng;
		group.count=Integer.MAX_VALUE; group.exact=exact; return group;
	}
	@Test public void compatibleProvidersCountOnlyInBoundsWeightsAndMarkPartialCellsEvenWithNoVisibleCenters(){
		var left=group("5/30/16",2.8125,-8.4375,false);
		var full=group("5/32/16",2.8125,2.8125,false);
		var outside=group("5/34/16",2.8125,14.0625,false);
		var result=FALLBACK.renderOverview(List.of(point("one",0,0)),List.of(left,full,outside),CAMERA);
		assertEquals(List.of(left,full),result.groups()); assertEquals(4_294_967_295L,result.people()); assertFalse(result.exact());
		assertThrows(UnsupportedOperationException.class,()->result.groups().clear());
		assertTrue(FALLBACK.renderOverview(List.of(),List.of(full,outside),CAMERA).exact());
		var small=new CameraState(-1,-1,1,1,0,0,12,null);
		var edge=FALLBACK.renderOverview(List.of(),List.of(full),small);
		assertTrue(edge.groups().isEmpty()); assertEquals(0,edge.people()); assertFalse(edge.exact());
		var wrap=new CameraState(-1,179,1,-179,0,180,14,null);
		var same=group("5/0/16",0,-179.5,true);
		var wrapped=FALLBACK.renderOverview(List.of(),List.of(same,full),wrap);
		assertTrue(wrapped.exact()); assertEquals(List.of(same),wrapped.groups());
	}
	@Test public void overviewUsesCanvasInsteadOfEnvelopeForExactLocationsAndAllCornersOfCoarseCells(){
		Viewport view=new Viewport(100,100,(lat,lng)->new Pixel((int)Math.round(50+(lat+lng)*5),(int)Math.round(50+(lng-lat)*5)),
				(x,y)->new Coordinate((x-y)*.1,(x+y-100)*.1));
		var envelope=MapProjection.envelope(view,CAMERA);
		var same=group("5/32/16",4,4,true); var outside=group("5/33/17",8,8,true);
		var clipped=group("5/32/16",2.8125,2.8125,false); // Northeast corner outside the rotated screen.
		var inner=group("6/64/32",1.40625,1.40625,false);
		var exact=MapProjection.groups(view,3,List.of(same,outside,inner),envelope);
		assertTrue(exact.complete()); assertTrue(exact.overview().exact()); assertEquals(4_294_967_297L,exact.overview().people());
		assertEquals(List.of(same,inner),exact.overview().groups()); assertEquals(new Pixel(90,50),exact.placed().get(0).pixel());
		var partial=MapProjection.groups(view,0,List.of(clipped),envelope);
		assertTrue(partial.complete()); assertFalse(partial.overview().exact()); assertTrue(partial.placed().get(0).approximate());
		var unseen=group("5/33/16",2.8125,8.4375,false);
		var edge=MapProjection.groups(view,0,List.of(unseen),envelope);
		assertTrue(edge.complete()); assertTrue(edge.placed().isEmpty()); assertFalse(edge.overview().exact());
	}
	@Test public void oversizedAndUnprojectableCellsNeverProveAnEmptyScreen(){
		var huge=group("2/4/2",22.5,22.5,false);
		Viewport view=new Viewport(100,100,(lat,lng)->new Pixel((int)(lng*10)-10,(int)(lat*10)-10),(x,y)->new Coordinate(1+y*.1,1+x*.1));
		var result=MapProjection.groups(view,0,List.of(huge),MapProjection.envelope(view,CAMERA));
		assertTrue(result.complete()); assertFalse(result.overview().exact()); assertTrue(result.placed().isEmpty());
		Viewport broken=new Viewport(100,100,(lat,lng)->{ if(lng==0) throw new IllegalStateException(); return new Pixel(50,50); },view.ground());
		var partial=MapProjection.groups(broken,1,List.of(huge,group("2/4/1",0,0,true)),null);
		assertFalse(partial.complete()); assertFalse(partial.overview().exact());
		assertEquals(2_147_483_648L,partial.overview().people()); assertEquals(List.of(huge),partial.overview().groups());
		assertFalse(MapProjection.groups(null,0,List.of(huge),null).complete());
	}
	@Test public void unavailableEdgeOrPointLowersConfidenceWithoutDiscardingVerifiedPeople(){
		int[] calls={0};
		Viewport view=new Viewport(100,100,(lat,lng)->{
			calls[0]++;
			if(lng<0) return null;
			if(lng>0) throw new IllegalArgumentException();
			return new Pixel(99,99);
		},(x,y)->x==0 && y==0 ? null : new Coordinate(y*.1,x*.1));
		assertFalse(MapProjection.envelope(view,CAMERA).complete());
		var a=point("a",0,0); var b=point("b",0,0);
		var result=MapProjection.visible(view,List.of(a,b,b,point("c",0,1),point("d",0,-1),point("e",0,-1)));
		assertFalse(result.complete()); assertEquals(List.of(a,b),result.points());
		assertEquals("One SDK call per display coordinate",3,calls[0]);
		assertFalse(MapProjection.visible(null,List.of(a)).complete());
		assertFalse(MapProjection.envelope(null,CAMERA).complete());
	}
}
