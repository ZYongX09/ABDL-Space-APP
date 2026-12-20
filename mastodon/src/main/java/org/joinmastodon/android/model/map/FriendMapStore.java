package org.joinmastodon.android.model.map;

import org.joinmastodon.android.ui.map.MapProvider.CameraState;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Main-thread session data. No SDK objects, bitmaps, locations, views or persistent storage. */
public final class FriendMapStore{
	private static final int MAX_TILES=48, MAX_POINTS=4096, MAX_BYTES=4*1024*1024, MAX_PAGES=32;
	private static final int REQUEST_TILES=16;
	private final LinkedHashMap<String,Block> cache=new LinkedHashMap<>(16,.75f,true);
	private int level=-1;
	private long revision,epoch;
	private CameraState camera;
	private MapModels.Settings settings;
	private boolean entered;

	private record Block(String token,List<MapModels.Point> points,long expires,long renew,long updated,int bytes){}
	public record Region(int level,List<String> keys,List<String> expanded){}
	public record Frame(List<MapModels.Point> points,boolean complete,long expires,long renew,long updated){}
	public record Query(String intent,List<MapSync.TileRequest> tiles,String cursor){}

	public void discardTiles(){ cache.clear(); level=-1; epoch++; }
	public void clear(){
		discardTiles(); camera=null; settings=null; revision=0;
	}
	public void endSession(){ clear(); entered=false; }
	public boolean firstEntry(){ boolean first=!entered; entered=true; return first; }
	public void remember(MapModels.Settings value,CameraState camera){
		if(value.settingsVersion!=revision){ clear(); revision=value.settingsVersion; }
		settings=value;
		this.camera=camera;
	}
	public CameraState camera(){ return camera; }
	public MapModels.Settings resume(long now){
		if(settings==null || camera==null || settings.settingsVersion!=revision || MapModels.accessFor(settings)!=MapModels.Access.READY) return null;
		Region region=region(camera,now);
		return region!=null && valid(region.keys,now) ? settings : null;
	}
	public void expire(long now){
		cache.values().removeIf(b->b.expires<=now);
		if(cache.isEmpty()) settings=null;
	}
	public void trim(Region region){
		if(region==null){ clear(); return; }
		cache.keySet().retainAll(region.keys);
	}
	private static int cell(double value,double origin,int count,double span){
		int i=Math.max(0,Math.min(count-1,(int)Math.floor((value+origin)/span)));
		if(i>0 && value<i*span-origin) i--;
		return i;
	}
	private static List<String> keys(CameraState camera,int z,double margin){
		int rows=1<<z,cols=rows*2;
		double span=180.0/rows;
		double width=camera.maxLng()-camera.minLng();
		if(width<0) width+=360;
		double dy=(camera.maxLat()-camera.minLat())*margin;
		int top=cell(camera.maxLat()+dy,90,rows,span),bottom=cell(camera.minLat()-dy,90,rows,span);
		double left=camera.minLng()-width*margin,right=camera.minLng()+width*(1+margin);
		int start=(int)Math.floor((left+180)/span),end=(int)Math.floor((right+180)/span);
		if(margin==0 && camera.minLng()<=camera.maxLng()){
			start=cell(camera.minLng(),180,cols,span); end=cell(camera.maxLng(),180,cols,span);
		}
		int nx=Math.min(cols,end-start+1);
		if(nx<1 || (long)nx*(top-bottom+1)>REQUEST_TILES) return List.of();
		List<String> result=new ArrayList<>();
		for(int y=bottom;y<=top;y++) for(int i=0;i<nx;i++) result.add(z+"/"+Math.floorMod(start+i,cols)+"/"+y);
		return result;
	}
	private boolean valid(List<String> keys,long now){
		if(keys.isEmpty()) return false;
		for(String key:keys){ Block b=cache.get(key); if(b==null || b.expires<=now) return false; }
		return true;
	}
	public Region region(CameraState camera,long now){
		if(camera==null || !Double.isFinite(camera.minLat()) || !Double.isFinite(camera.maxLat()) || !Double.isFinite(camera.minLng()) || !Double.isFinite(camera.maxLng())
				|| camera.minLat()>camera.maxLat() || camera.minLat()<-90 || camera.maxLat()>90 || Math.abs(camera.minLng())>180 || Math.abs(camera.maxLng())>180) return null;
		if(level>=0){
			List<String> existing=keys(camera,level,0);
			if(valid(existing,now)) return new Region(level,existing,existing);
		}
		double width=camera.maxLng()-camera.minLng();
		if(width<0) width+=360;
		double edge=Math.max(camera.maxLat()-camera.minLat(),width);
		int preferred=0;
		while(preferred<12 && edge<=2.25*(180.0/(1<<(preferred+1)))) preferred++;
		// Reuse a complete coarser snapshot even after a zoom or a return from another city.
		for(int z=12;z>=0;z--){
			if(z==level || cache.isEmpty()) continue;
			List<String> known=keys(camera,z,0);
			if(valid(known,now)) return new Region(z,known,known);
		}
		List<String> covered=keys(camera,preferred,0);
		if(level>=0 && Math.abs(level-preferred)<=1){
			List<String> nearby=keys(camera,level,0);
			if(!nearby.isEmpty() && !Collections.disjoint(nearby,cache.keySet())){ preferred=level; covered=nearby; }
		}
		if(covered.isEmpty()) return null;
		List<String> expanded=covered;
		if(!Collections.disjoint(covered,cache.keySet())){
			List<String> padding=keys(camera,preferred,.24);
			if(padding.containsAll(covered) && padding.size()<=covered.size()+6) expanded=padding;
		}
		return new Region(preferred,covered,expanded);
	}
	public Frame frame(Region region,long now){
		List<MapModels.Point> points=new ArrayList<>();
		long expires=Long.MAX_VALUE,renew=Long.MAX_VALUE,updated=Long.MAX_VALUE;
		boolean complete=true;
		for(String key:region.keys){
			Block b=cache.get(key);
			if(b==null || b.expires<=now){ complete=false; continue; }
			points.addAll(b.points);
			expires=Math.min(expires,b.expires); renew=Math.min(renew,b.renew); updated=Math.min(updated,b.updated);
		}
		return new Frame(points,complete,expires,renew,updated==Long.MAX_VALUE?0:updated);
	}
	public Batch begin(Region region,boolean manual,long now){
		boolean complete=valid(region.keys,now);
		if(complete && !manual && frame(region,now).renew>now) return null;
		List<String> targets=complete || manual ? region.keys : region.expanded;
		List<MapSync.TileRequest> requests=new ArrayList<>();
		int known=0;
		for(String key:targets){
			Block b=cache.get(key);
			String token=b!=null && b.expires>now && (!manual || complete) ? b.token : null;
			if(token!=null) known++;
			requests.add(new MapSync.TileRequest(key,token));
		}
		String intent=known==targets.size() ? (manual?"refresh":"check") : known>0?"extend":"open";
		return new Batch(new Query(intent,requests,null),region,manual,now);
	}
	public enum Result{ MORE, DONE, INVALIDATED, STALE, LIMIT, INVALID }
	public final class Batch{
		private final long start,version=revision,owner=epoch;
		private final Region region;
		private final boolean manual;
		private final Map<String,Block> staged=new LinkedHashMap<>();
		private final Map<String,String> cursors=new LinkedHashMap<>();
		private final Set<String> seenCursors=new HashSet<>(),ids=new HashSet<>();
		private long deadline=Long.MAX_VALUE;
		private int pointCount,bytes,pages;
		private boolean finished;
		private Query current;
		private Batch(Query query,Region region,boolean manual,long now){
			this.current=query; this.region=region; this.manual=manual; start=now;
		}
		public Query query(){ return current; }
		public boolean manual(){ return manual; }
		public Region region(){ return region; }
		public long version(){ return version; }
		public long deadline(){ return deadline; }
		public boolean current(){ return !finished && owner==epoch && version==revision; }
		public Result accept(MapSync.Reply reply,long sent,long now,long wall){
			if(!current()) return Result.STALE;
			finished=true;
			if(reply==null || !reply.matches(current.intent,version,current.tiles) || sent<start || now<sent) return Result.INVALID;
			deadline=Math.min(deadline,sent+reply.validForMs);
			if(deadline<=now) return Result.STALE;
			// An invalidated block wins even over a successful replacement in the same response.
			for(MapSync.Tile t:reply.tiles) if("invalidate".equals(t.state)){
				cache.clear(); epoch++;
				return Result.INVALIDATED;
			}
			boolean page="page".equals(current.intent);
			for(MapSync.Tile t:reply.tiles){
				boolean unchanged="unchanged".equals(t.state);
				Block prior=page?staged.get(t.key):cache.get(t.key);
				if((unchanged || page) && (prior==null || !prior.token.equals(t.token))) return Result.INVALID;
				List<MapModels.Point> data=unchanged?prior.points:t.points;
				int size=0;
				for(MapModels.Point p:data){
					if(p==null || p.id==null || !ids.add(p.id)) return Result.INVALID;
					size+=estimate(p);
				}
				bytes+=size; pointCount+=data.size();
				if(bytes>MAX_BYTES || pointCount>MAX_POINTS) return Result.LIMIT;
				if(page){
					if(!current.cursor.equals(cursors.get(t.key))) return Result.INVALID;
					prior.points.addAll(data); data=prior.points; size+=prior.bytes;
				}else if(!unchanged) data=new ArrayList<>(data);
				if(!t.complete){
					if(t.nextCursor==null || !seenCursors.add(t.nextCursor)) return Result.INVALID;
					cursors.put(t.key,t.nextCursor);
				}else cursors.remove(t.key);
				staged.put(t.key,new Block(t.token,data,0,0,unchanged && !manual?prior.updated:wall,size));
			}
			if(!cursors.isEmpty()){
				if(++pages>MAX_PAGES) return Result.LIMIT;
				String key=cursors.keySet().iterator().next();
				current=new Query("page",List.of(new MapSync.TileRequest(key,staged.get(key).token)),cursors.get(key));
				finished=false;
				return Result.MORE;
			}
			long renew=deadline-Math.min(10_000,(deadline-start)/5);
			// Expiring authorities are not a reason to busy-loop indefinitely on a static screen.
			if(renew-now<1000) renew=deadline;
			// A different zoom can cover the same location under different anonymous keys.
			// A manual refresh must not let an older overlapping snapshot win on the next zoom.
			if(manual) cache.clear();
			for(Map.Entry<String,Block> e:staged.entrySet()){
				Block b=e.getValue();
				cache.put(e.getKey(),new Block(b.token,b.points,deadline,renew,b.updated,b.bytes));
			}
			level=region.level;
			epoch++;
			int n=0,weight=0;
			for(Block b:cache.values()){ n+=b.points.size(); weight+=b.bytes; }
			var entries=cache.entrySet().iterator();
			while(entries.hasNext() && (cache.size()>MAX_TILES || n>MAX_POINTS || weight>MAX_BYTES)){
				Map.Entry<String,Block> e=entries.next();
				if(staged.containsKey(e.getKey())) continue;
				n-=e.getValue().points.size(); weight-=e.getValue().bytes; entries.remove();
			}
			return Result.DONE;
		}
	}
	private static int estimate(MapModels.Point p){
		return 256+2*p.id.length()+(p.account==null?0:128+2*(length(p.account.avatar)+length(p.account.username)+length(p.account.displayName)+length(p.account.id)));
	}
	private static int length(String value){ return value==null?0:value.length(); }
}
