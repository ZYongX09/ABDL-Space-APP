package org.joinmastodon.android.model.map;

import org.joinmastodon.android.ui.map.MapProvider.CameraState;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Main-thread, account-session data only. All times except the UI's updated timestamp are elapsed times. */
public final class FriendMapStore{
	// Both the committed LRU and the private work set are independently bounded. Pages include the first reply.
	public static final int MAX_TILES=48, MAX_POINTS=4096, MAX_BYTES=4*1024*1024, MAX_PAGES=32;
	private static final int MAX_LEVEL=12, MAX_EXTRA=6, MAX_TOKEN_HISTORY=32;
	private static final long TOKEN_MS=30*60_000L, LOW_MEMORY_MS=60_000;
	private final LinkedHashMap<String,Block> cache=new LinkedHashMap<>(16,.75f,true);
	private int level=-1,levels;
	private long revision,epoch,clock,noPrefetchUntil;
	private CameraState camera;
	private MapModels.Settings settings;
	private boolean entered,enhanced;
	private List<String> frameKeys;
	private Frame lastFrame;

	// The same Lease instance means ALL these blocks were checked in one atomic publication.
	private record Lease(long serial,long expires,long renew){}
	private record Token(String value,long until,List<String> retired){
		boolean contains(String other){ return value.equals(other) || retired.contains(other); }
		Token rotate(String next){
			if(value.equals(next)) return this;
			List<String> history=new ArrayList<>(retired);
			history.add(value);
			// A chain cannot extend the retention of its oldest credential.
			return new Token(next,until,history);
		}
	}
	// null groups means detail. An empty overview is NOT an empty, patchable detail block.
	private record Data(Token token,List<MapModels.Point> points,List<MapModels.Group> groups,long bytes){}
	private record Block(Data data,long updated,Lease lease){}
	public record Usage(int tiles,int points,int groups,long bytes){}
	public record Region(int level,List<String> keys,List<String> expanded){
		public Region{
			keys=List.copyOf(keys);
			expanded=List.copyOf(expanded);
			if(keys.isEmpty() || expanded.size()>MapSync.MAX_TILES || !expanded.containsAll(keys)
					|| new HashSet<>(keys).size()!=keys.size() || new HashSet<>(expanded).size()!=expanded.size())
				throw new IllegalArgumentException("Invalid map region");
		}
	}
	public record Frame(List<MapModels.Point> points,boolean complete,long expires,long renew,long updated,List<MapModels.Group> groups){
		public Frame(List<MapModels.Point> points,boolean complete,long expires,long renew,long updated){
			this(points,complete,expires,renew,updated,List.of());
		}
		/** Candidate population before screen projection; not necessarily the visible total. */
		public long population(){
			long total=points.size();
			for(MapModels.Group group:groups) total+=group.count;
			return total;
		}
	}
	public record Query(String intent,List<MapSync.TileRequest> tiles,String cursor){
		public Query{ tiles=List.copyOf(tiles); }
		@Override public String toString(){ return "Query["+intent+", redacted]"; }
	}

	private void forgetFrame(){ frameKeys=null; lastFrame=null; }
	public void discardTiles(){ cache.clear(); forgetFrame(); level=-1; levels=0; epoch++; }
	public void clear(){
		discardTiles(); camera=null; settings=null; revision=0; enhanced=false;
	}
	public void endSession(){ clear(); entered=false; }
	public boolean firstEntry(){ boolean first=!entered; entered=true; return first; }
	private static boolean enhanced(MapModels.Settings value){
		return value.capabilities!=null && value.capabilities.mapFeatures==1;
	}
	private boolean authorized(){
		if(settings==null) return false;
		if(settings.settingsVersion==revision && enhanced(settings)==enhanced && MapModels.accessFor(settings)==MapModels.Access.READY) return true;
		// Settings is a mutable DTO. A gate loss observed here must not be reversible by editing it back.
		clear(); return false;
	}
	public void remember(MapModels.Settings value,CameraState camera){
		if(MapModels.accessFor(value)!=MapModels.Access.READY || value.settingsVersion<=0){ clear(); return; }
		if(value.settingsVersion!=revision || enhanced(value)!=enhanced) clear();
		revision=value.settingsVersion; enhanced=enhanced(value); settings=value;
		this.camera=camera;
	}
	public CameraState camera(){ return camera; }
	public MapModels.Settings resume(long now){
		if(!authorized() || camera==null) return null;
		Region region=region(camera,now);
		return region!=null && covering(region.keys,clock,true)!=null ? settings : null;
	}
	public void expire(long now){
		clock=Math.max(clock,now);
		if(lastFrame!=null && lastFrame.expires<=clock) forgetFrame();
		// An expired snapshot can only be a baseline for a server check, never an authority to render.
		cache.values().removeIf(b->b.lease.expires<=clock && b.data.token.until<=clock);
	}
	public void trim(Region region){ trim(region,clock); }
	public void trim(Region region,long now){
		clock=Math.max(clock,now);
		noPrefetchUntil=clock+LOW_MEMORY_MS;
		if(region==null){ discardTiles(); return; }
		epoch++; forgetFrame();
		cache.entrySet().removeIf(e->e.getValue().lease.expires<=clock || !region.keys.contains(e.getKey()));
	}
	public Usage usage(){
		int points=0,groups=0;
		long bytes=0;
		for(Block b:cache.values()){
			points+=b.data.points.size(); bytes+=b.data.bytes;
			if(b.data.groups!=null) groups+=b.data.groups.size();
		}
		return new Usage(cache.size(),points,groups,bytes);
	}

	private record Cell(int z,int x,int y){
		static Cell of(String key){
			int a=key.indexOf('/'),b=key.lastIndexOf('/');
			return new Cell(Integer.parseInt(key.substring(0,a)),Integer.parseInt(key.substring(a+1,b)),Integer.parseInt(key.substring(b+1)));
		}
		String neighbor(int dx,int dy){
			int row=y+dy;
			return row<0 || row>=1<<z ? null : z+"/"+Math.floorMod(x+dx,2<<z)+"/"+row;
		}
		boolean intersects(Cell other){
			if(z<other.z) return other.intersects(this);
			return (x>>(z-other.z))==other.x && (y>>(z-other.z))==other.y;
		}
	}
	private static int cell(double value,double origin,int count,double span){
		int i=Math.max(0,Math.min(count-1,(int)Math.floor((value+origin)/span)));
		if(i>0 && value<i*span-origin) i--;
		return i;
	}
	private static double width(CameraState camera){
		double w=camera.maxLng()-camera.minLng();
		return w<0?w+360:w;
	}
	private static List<String> keys(CameraState camera,int z,double margin){
		int rows=1<<z,cols=rows*2;
		double span=180.0/rows,dy=(camera.maxLat()-camera.minLat())*margin,dx=width(camera)*margin;
		int top=cell(camera.maxLat()+dy,90,rows,span),bottom=cell(camera.minLat()-dy,90,rows,span);
		// Compute both endpoints directly, even for a wrapped view: +180 and -180 belong to different cells.
		double west=camera.minLng()-dx,east=camera.maxLng()+dx;
		int start=west<-180?cell(west+360,180,cols,span)-cols:cell(west,180,cols,span);
		int end=east>180?cell(east-360,180,cols,span)+cols:cell(east,180,cols,span);
		if(camera.minLng()>camera.maxLng()) end+=cols;
		int nx=Math.min(cols,end-start+1);
		if(nx<1 || (long)nx*(top-bottom+1)>MapSync.MAX_TILES) return List.of();
		List<String> result=new ArrayList<>(nx*(top-bottom+1));
		for(int y=bottom;y<=top;y++) for(int i=0;i<nx;i++) result.add(z+"/"+Math.floorMod(start+i,cols)+"/"+y);
		return result;
	}
	private Lease covering(List<String> keys,long now,boolean allowOverview){
		Lease lease=null;
		for(String key:keys){
			Block b=cache.get(key);
			if(b==null || b.lease.expires<=now || lease!=null && b.lease!=lease || !allowOverview && b.data.groups!=null) return null;
			lease=b.lease;
		}
		return lease;
	}
	private boolean live(String key){
		Block b=cache.get(key);
		return b!=null && b.lease.expires>clock;
	}
	private boolean canPrefetch(){
		if(clock<noPrefetchUntil) return false;
		Usage usage=usage();
		return usage.points<MAX_POINTS*3/4 && usage.bytes<MAX_BYTES*3/4;
	}
	private List<String> expand(CameraState camera,int z,List<String> covered){
		if(level!=z || cache.isEmpty() || !canPrefetch()) return covered;
		int limit=Math.min(MapSync.MAX_TILES,covered.size()+MAX_EXTRA);
		Set<String> result=new LinkedHashSet<>(covered);
		boolean nearby=false;
		for(String key:covered){
			if(live(key)){ nearby=true; continue; }
			// One-cell look-ahead helps even when a small viewport jumps directly over a cell edge.
			Cell cell=Cell.of(key);
			for(int d=0;d<4;d++){
				int dx=d<2?2*d-1:0,dy=d>=2?2*d-5:0;
				String behind=cell.neighbor(-dx,-dy),ahead=cell.neighbor(dx,dy);
				if(behind==null || !live(behind)) continue;
				nearby=true;
				if(ahead!=null && result.size()<limit) result.add(ahead);
			}
		}
		if(!nearby) return covered;
		List<String> padding=keys(camera,z,.24);
		if(padding.size()<=limit) for(String key:padding) if(result.size()<limit) result.add(key);
		return new ArrayList<>(result);
	}
	public Region region(CameraState camera,long now){
		if(camera==null || !Double.isFinite(camera.minLat()) || !Double.isFinite(camera.maxLat()) || !Double.isFinite(camera.minLng()) || !Double.isFinite(camera.maxLng())
				|| camera.minLat()>camera.maxLat() || camera.minLat()<-90 || camera.maxLat()>90 || Math.abs(camera.minLng())>180 || Math.abs(camera.maxLng())>180) return null;
		clock=Math.max(clock,now);
		double edge=Math.max(camera.maxLat()-camera.minLat(),width(camera));
		int preferred=0;
		while(preferred<MAX_LEVEL && edge<=2.25*(180.0/(1<<(preferred+1)))) preferred++;
		// Any complete detail view is lossless. A coarser overview must never pin the next zoom step.
		Region overview=null;
		for(int z=MAX_LEVEL;z>=0;z--){
			if((levels&(1<<z))==0) continue;
			List<String> known=keys(camera,z,0);
			if(covering(known,clock,false)!=null) return new Region(z,known,known);
			if(z==preferred && covering(known,clock,true)!=null) overview=new Region(z,known,known);
		}
		if(overview!=null) return overview;
		List<String> covered=keys(camera,preferred,0);
		if(level>=0 && Math.abs(level-preferred)==1){
			List<String> nearby=keys(camera,level,0);
			boolean shared=false,coarse=false;
			for(String key:nearby){
				Block b=cache.get(key);
				if(b==null) continue;
				if(b.lease.expires>clock) shared=true;
				if(b.data.groups!=null) coarse=true;
			}
			if(shared && !coarse){ preferred=level; covered=nearby; }
		}
		if(covered.isEmpty()) return null;
		return new Region(preferred,covered,expand(camera,preferred,covered));
	}
	public Frame frame(Region region,long now){
		clock=Math.max(clock,now);
		if(!authorized() || region==null) return new Frame(List.of(),false,Long.MAX_VALUE,Long.MAX_VALUE,0);
		if(lastFrame!=null && lastFrame.expires>clock && region.keys.equals(frameKeys)) return lastFrame;
		// Never concatenate independently anonymised opens. Show at most the newest cohort while checking the rest.
		Lease latest=null;
		for(String key:region.keys){
			Block b=cache.get(key);
			if(b!=null && b.lease.expires>clock && (latest==null || latest.serial<b.lease.serial)) latest=b.lease;
		}
		if(latest==null){ forgetFrame(); return new Frame(List.of(),false,Long.MAX_VALUE,Long.MAX_VALUE,0); }
		List<MapModels.Point> points=new ArrayList<>();
		List<MapModels.Group> groups=new ArrayList<>();
		long updated=Long.MAX_VALUE;
		boolean complete=true;
		for(String key:region.keys){
			Block b=cache.get(key);
			if(b==null || b.lease!=latest){ complete=false; continue; }
			points.addAll(b.data.points);
			if(b.data.groups!=null) groups.addAll(b.data.groups);
			updated=Math.min(updated,b.updated);
		}
		frameKeys=region.keys;
		return lastFrame=new Frame(List.copyOf(points),complete,latest.expires,latest.renew,updated,List.copyOf(groups));
	}
	private String token(String key,boolean manual){
		Block b=cache.get(key);
		if(b==null || b.data.token.until<=clock || manual && b.data.token.retired.size()>=MAX_TOKEN_HISTORY) return null;
		return b.data.token.value;
	}
	private static Query open(Region region){
		List<MapSync.TileRequest> requests=new ArrayList<>();
		for(String key:region.keys) requests.add(new MapSync.TileRequest(key,null));
		return new Query("open",requests,null);
	}
	public Batch begin(Region region,boolean manual,long now){
		if(region==null || !authorized()) return null;
		expire(now);
		Lease lease=covering(region.keys,clock,true);
		if(!manual && lease!=null && lease.renew>clock) return null;
		boolean allKnown=true;
		for(String key:region.keys) if(token(key,manual)==null){ allKnown=false; break; }
		if(manual && !allKnown) return new Batch(open(region),region,true,clock);
		List<String> targets=allKnown || !canPrefetch()?region.keys:region.expanded;
		List<MapSync.TileRequest> requests=new ArrayList<>();
		int known=0;
		for(String key:targets){
			String token=token(key,manual);
			if(token!=null) known++;
			requests.add(new MapSync.TileRequest(key,token));
		}
		String intent=allKnown?(manual?"refresh":"check"):known>0?"extend":"open";
		return new Batch(new Query(intent,requests,null),region,manual,clock);
	}
	public enum Result{ MORE, DONE, INVALIDATED, STALE, LIMIT, INVALID }
	public final class Batch{
		private final long start,version=revision,owner=++epoch;
		private final Region region;
		private final boolean manual,enhanced=FriendMapStore.this.enhanced;
		private final Map<String,Block> staged=new LinkedHashMap<>();
		private final Map<String,String> cursors=new LinkedHashMap<>();
		private final Set<String> seenCursors=new HashSet<>(),ids=new HashSet<>(),abandonedTokens=new HashSet<>();
		private final List<Cell> changed=new ArrayList<>();
		private long deadline=Long.MAX_VALUE,notBefore,bytes;
		private int pointCount,pages;
		private boolean finished,canRebuild;
		private Query current;
		private Batch(Query query,Region region,boolean manual,long now){
			current=query; this.region=region; this.manual=manual; start=notBefore=now;
			canRebuild=enhanced && (!"open".equals(query.intent) || query.tiles.size()>region.keys.size());
		}
		public Query query(){ return current; }
		public boolean manual(){ return manual; }
		public boolean enhanced(){ return enhanced; }
		public Region region(){ return region; }
		public long version(){ return version; }
		public long deadline(){ return deadline; }
		public int pages(){ return pages; }
		public boolean current(){ return !finished && owner==epoch && version==revision && authorized(); }
		public Result accept(MapSync.Reply reply,long sent,long now,long wall){
			if(!current()) return Result.STALE;
			finished=true;
			if(reply==null || sent<notBefore || now<sent || !reply.matches(current.intent,version,current.tiles,enhanced)) return Result.INVALID;
			clock=Math.max(clock,now); notBefore=clock; pages++;
			// Security invalidation wins even over an expired response or an oversized sibling tile.
			for(MapSync.Tile t:reply.tiles) if("invalidate".equals(t.state)){
				discardTiles(); return Result.INVALIDATED;
			}
			deadline=Math.min(deadline,sent+reply.validForMs);
			if(deadline<=clock) return Result.STALE;
			boolean page="page".equals(current.intent);
			if(!page) for(MapSync.TileRequest request:current.tiles) if(request.token()!=null){
				Block prior=cache.get(request.key());
				if(prior==null || prior.data.token.until<=sent || !prior.data.token.value.equals(request.token())) return Result.STALE;
			}
			for(MapSync.Tile t:reply.tiles){
				Result result=stage(t,page,sent,wall);
				if(result==Result.LIMIT) return rebuild();
				if(result!=Result.DONE) return result;
			}
			if(!cursors.isEmpty()){
				if(pages+cursors.size()>MAX_PAGES) return Result.LIMIT;
				String key=cursors.keySet().iterator().next();
				current=new Query("page",List.of(new MapSync.TileRequest(key,staged.get(key).data.token.value)),cursors.get(key));
				finished=false; return Result.MORE;
			}
			publish();
			return Result.DONE;
		}
		private Result stage(MapSync.Tile t,boolean page,long sent,long wall){
			Block prior=page?staged.get(t.key):cache.get(t.key);
			boolean unchanged="unchanged".equals(t.state),patch="patch".equals(t.state);
			if(page && (prior==null || !current.cursor.equals(cursors.get(t.key)) || !prior.data.token.value.equals(t.token))) return Result.INVALID;
			if(abandonedTokens.contains(t.token)) return Result.INVALID;
			if(patch){
				if(prior==null || prior.data.groups!=null) return Result.INVALID;
				for(Block b:cache.values()) if(b.data.token.contains(t.token)) return Result.INVALID;
				for(Block b:staged.values()) if(b.data.token.value.equals(t.token)) return Result.INVALID;
			}
			if(!t.complete){
				if(!seenCursors.add(t.nextCursor)) return Result.INVALID;
				cursors.put(t.key,t.nextCursor);
			}else cursors.remove(t.key);
			Data data;
			if(unchanged){
				data=prior.data;
				for(MapModels.Point p:data.points) if(!ids.add(p.id)) return Result.INVALID;
				bytes+=data.bytes; pointCount+=data.points.size();
			}else{
				List<MapModels.Point> incoming=patch?patch(prior.data.points,t.points):t.points;
				if(incoming==null) return Result.INVALID;
				Token token=page?prior.data.token:"refresh".equals(current.intent)?prior.data.token.rotate(t.token):new Token(t.token,sent+TOKEN_MS,List.of());
				long size=page?0:estimate(t.key,token,t.groups);
				if(page && enhanced && t.complete){
					if(t.snapshotToken==null || abandonedTokens.contains(t.snapshotToken)) return Result.INVALID;
					for(Block b:cache.values()) if(b.data.token.contains(t.snapshotToken)) return Result.INVALID;
					for(Block b:staged.values()) if(b.data.token.contains(t.snapshotToken)) return Result.INVALID;
					token=token.rotate(t.snapshotToken);
					size+=48+2L*t.snapshotToken.length();
				}
				for(MapModels.Point p:incoming){
					if(!ids.add(p.id)) return Result.INVALID;
					size+=estimate(p);
				}
				bytes+=size; pointCount+=incoming.size();
				if(bytes>MAX_BYTES || pointCount>MAX_POINTS) return Result.LIMIT;
				if(page){
					// Only an unpublished replace chain owns a mutable list. Never append into an LRU block.
					prior.data.points.addAll(incoming);
					data=new Data(token,prior.data.points,null,prior.data.bytes+size);
				}else{
					data=new Data(token,patch?incoming:new ArrayList<>(incoming),t.groups==null?null:List.copyOf(t.groups),size);
					changed.add(Cell.of(t.key));
				}
			}
			if(bytes>MAX_BYTES || pointCount>MAX_POINTS) return Result.LIMIT;
			staged.put(t.key,new Block(data,unchanged && !manual?prior.updated:wall,null));
			return Result.DONE;
		}
		private Result rebuild(){
			// Old detail tokens or speculative padding can exceed the joint budget. One unpadded open lets
			// the server choose overview at the current density. Never reset the lease, page or replay budgets.
			if(!canRebuild || pages>=MAX_PAGES) return Result.LIMIT;
			if("page".equals(current.intent)) abandonedTokens.add(current.tiles.get(0).token());
			for(String key:cursors.keySet()) if(staged.containsKey(key)) abandonedTokens.add(staged.get(key).data.token.value);
			canRebuild=false; staged.clear(); changed.clear(); cursors.clear(); ids.clear(); bytes=pointCount=0;
			current=open(region); finished=false; return Result.MORE;
		}
		private void publish(){
			long renew=deadline-Math.min(10_000,(deadline-start)/5);
			if(renew-clock<1000) renew=deadline;
			Lease lease=new Lease(owner,deadline,renew);
			forgetFrame();
			if(!changed.isEmpty()) cache.entrySet().removeIf(entry->{
				Cell old=Cell.of(entry.getKey());
				// Only a coarse, identity-free overview can survive automatic refinement of one of its children.
				for(Cell cell:changed) if(old.z!=cell.z && old.intersects(cell)
						&& (manual || old.z>cell.z || entry.getValue().data.groups==null)) return true;
				return false;
			});
			for(Map.Entry<String,Block> e:staged.entrySet()){
				Block b=e.getValue();
				cache.put(e.getKey(),new Block(b.data,b.updated,lease));
			}
			level=region.level; levels|=1<<level;
			Usage usage=usage();
			int n=usage.points;
			long weight=usage.bytes;
			// Prefer throwing out dead baselines before evicting an unrelated, still authorised city.
			for(int pass=0;pass<2;pass++){
				var entries=cache.entrySet().iterator();
				while(entries.hasNext() && (cache.size()>MAX_TILES || n>MAX_POINTS || weight>MAX_BYTES)){
					Block b=entries.next().getValue();
					if(b.lease==lease || pass==0 && b.lease.expires>clock) continue;
					n-=b.data.points.size(); weight-=b.data.bytes; entries.remove();
				}
			}
		}
	}

	/** Server decides the candidate ratio. Only named upserts; never infer an anonymous member's identity. */
	private static List<MapModels.Point> patch(List<MapModels.Point> previous,List<MapModels.Point> changes){
		if(changes.isEmpty()) return previous;
		Map<String,MapModels.Point> delta=new LinkedHashMap<>();
		for(MapModels.Point p:changes) if(p.anonymous || delta.put(p.id,p)!=null) return null;
		List<MapModels.Point> result=new ArrayList<>(previous.size()+changes.size());
		for(MapModels.Point p:previous){
			MapModels.Point next=delta.remove(p.id);
			if(next!=null && (p.anonymous || p.lat!=next.lat || p.lng!=next.lng || !p.precisionLevel.equals(next.precisionLevel))) return null;
			result.add(next==null?p:next);
		}
		result.addAll(delta.values());
		return result;
	}
	private static long estimate(String key,Token token,List<MapModels.Group> groups){
		long size=256+2L*(key.length()+token.value.length());
		for(String value:token.retired) size+=48+2L*value.length();
		if(groups!=null) for(MapModels.Group group:groups) size+=144+2L*group.key.length();
		return size;
	}
	private static long estimate(MapModels.Point p){
		return 256+2L*p.id.length()+(p.account==null?0:128+2L*(length(p.account.avatar)+length(p.account.username)+length(p.account.displayName)+length(p.account.id)));
	}
	private static long length(String value){ return value==null?0:value.length(); }
}
