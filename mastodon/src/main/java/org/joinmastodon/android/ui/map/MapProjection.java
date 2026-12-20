package org.joinmastodon.android.ui.map;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;

import org.joinmastodon.android.model.map.MapModels;
import org.joinmastodon.android.ui.map.MapProvider.CameraState;

/** The coverage envelope is not the visibility test for a rotated/tilted SDK map. */
final class MapProjection{
	private MapProjection(){}

	record Pixel(int x,int y){}
	interface ToScreen{ Pixel project(double lat,double lng); }
	interface ToGround{ MapCoordinateConverter.Coordinate project(int x,int y); }
	record Viewport(int width,int height,ToScreen screen,ToGround ground){
		boolean usable(){ return width>0 && height>0 && screen!=null && ground!=null; }
		boolean includes(Pixel p){ return p.x>=0 && p.x<width && p.y>=0 && p.y<height; }
	}
	record Envelope(CameraState camera,boolean complete){}
	record Placed(MapModels.Point point,Pixel pixel){}
	record Visible(List<MapModels.Point> points,List<Placed> placed,boolean complete){}

	/** Sample the four sides, including all corners. Transient sheet insets are not a crop. */
	static Envelope envelope(Viewport viewport,CameraState fallback){
		if(viewport==null || !viewport.usable() || fallback==null) return new Envelope(fallback,false);
		double middle=fallback.centerLng(),west=middle,east=middle;
		double south=fallback.centerLat(),north=south,previous=middle;
		boolean complete=true,world=false;
		// Walk the perimeter in order so we can detect a repeated world at very low zoom.
		final int steps=8;
		for(int i=0;i<4*steps;i++){
			int side=i/steps,step=i%steps;
			int x=switch(side){ case 0 -> viewport.width*step/steps; case 1 -> viewport.width; case 2 -> viewport.width*(steps-step)/steps; default -> 0; };
			int y=switch(side){ case 1 -> viewport.height*step/steps; case 2 -> viewport.height; case 3 -> viewport.height*(steps-step)/steps; default -> 0; };
			MapCoordinateConverter.Coordinate sample;
			try{ sample=viewport.ground.project(x,y); }
			catch(RuntimeException ignored){ sample=null; }
			if(sample==null){ complete=false; continue; }
			double lng=middle+wrap(sample.longitude()-middle);
			if(Math.abs(lng-previous)>180) world=true;
			previous=lng;
			west=Math.min(west,lng); east=Math.max(east,lng);
			south=Math.min(south,sample.latitude()); north=Math.max(north,sample.latitude());
		}
		if(south==north || west==east) return new Envelope(fallback,false);
		// SDK screen coordinates round to an integral pixel. Include a guard pixel in the
		// coarse envelope; it never adds a person to the final screen-space test.
		double padLat=(north-south)/viewport.height,padLng=(east-west)/viewport.width;
		west-=padLng; east+=padLng;
		world|=east-west>=360;
		CameraState camera=new CameraState(Math.max(-90,south-padLat),world?-180:wrap(west),
				Math.min(90,north+padLat),world?180:wrap(east),fallback.centerLat(),middle,fallback.zoom(),fallback.regionId());
		return new Envelope(camera,complete);
	}

	private static double wrap(double lng){
		lng%=360;
		return lng>180 ? lng-360 : lng< -180 ? lng+360 : lng;
	}

	/** Project a protected location once, even when many distinct people share it. */
	static Visible visible(Viewport viewport,List<MapModels.Point> candidates){ return visible(viewport,candidates,null); }
	static Visible visible(Viewport viewport,List<MapModels.Point> candidates,Envelope envelope){
		if(viewport==null || !viewport.usable()) return new Visible(List.of(),List.of(),false);
		// A zoomed-in camera may be served from a much larger, already verified partition.
		// Only the sampled SDK envelope (not a requested camera or a failed sample) can cull
		// distant candidates before JNI. Leave room for nonlinear GCJ/BD boundary offsets.
		CameraState coarse=envelope!=null && envelope.complete && candidates!=null && candidates.size()>128 ? envelope.camera : null;
		Map<MapCoordinateConverter.Coordinate,Pixel> pixels=new HashMap<>();
		List<Placed> placed=new ArrayList<>();
		boolean[] complete={candidates!=null};
		List<MapModels.Point> points=filter(candidates,point->{
			if(coarse!=null && !nearBounds(coarse,point.lat,point.lng)) return false;
			var location=new MapCoordinateConverter.Coordinate(point.lat,point.lng);
			Pixel pixel=pixels.get(location);
			if(pixel==null){
				if(!pixels.containsKey(location)){
					try{ pixel=viewport.screen.project(point.lat,point.lng); }
					catch(RuntimeException ignored){ /* One unavailable projection must not blank the others. */ }
					pixels.put(location,pixel);
				}
				if(pixel==null){ complete[0]=false; return false; }
			}
			if(!viewport.includes(pixel)) return false;
			placed.add(new Placed(point,pixel)); return true;
		},()->complete[0]=false);
		return new Visible(points,placed,complete[0]);
	}

	static boolean valid(MapModels.Point point){
		return point!=null && point.id!=null && !point.id.isBlank()
				&& point.lat>=-90 && point.lat<=90 && point.lng>=-180 && point.lng<=180;
	}

	private static boolean nearBounds(CameraState camera,double lat,double lng){
		final double guard=.03;
		if(lat<camera.minLat()-guard || lat>camera.maxLat()+guard) return false;
		double west=camera.minLng(),east=camera.maxLng();
		if(west<=east ? lng>=west && lng<=east : lng>=west || lng<=east) return true;
		return Math.abs(wrap(lng-west))<=guard || Math.abs(wrap(lng-east))<=guard;
	}

	static boolean contains(CameraState camera,double lat,double lng){
		if(camera==null || !(lat>=camera.minLat() && lat<=camera.maxLat())) return false;
		double west=camera.minLng(),east=camera.maxLng();
		return west<=east ? lng>=west && lng<=east : lng>=west || lng<=east;
	}

	static List<MapModels.Point> inBounds(List<MapModels.Point> candidates,CameraState camera){
		return filter(candidates,p->contains(camera,p.lat,p.lng));
	}

	static List<MapModels.Point> unique(List<MapModels.Point> candidates){
		return filter(candidates,p->true);
	}

	/** Keep source order. Only the opaque point key can identify an anonymous record. */
	private static List<MapModels.Point> filter(List<MapModels.Point> candidates,Predicate<MapModels.Point> visible){
		return filter(candidates,visible,()->{});
	}
	private static List<MapModels.Point> filter(List<MapModels.Point> candidates,Predicate<MapModels.Point> visible,Runnable invalid){
		List<MapModels.Point> result=new ArrayList<>();
		if(candidates==null || candidates.isEmpty()) return result;
		Set<String> ids=new HashSet<>(),accounts=new HashSet<>();
		for(MapModels.Point point:candidates){
			if(!valid(point)){ invalid.run(); continue; }
			if(ids.contains(point.id)) continue;
			String account=!point.anonymous && point.account!=null ? point.account.id : null;
			boolean identified=account!=null && !account.isBlank();
			if(identified && accounts.contains(account) || !visible.test(point)) continue;
			ids.add(point.id);
			if(identified) accounts.add(account);
			result.add(point);
		}
		return result;
	}
}
