package org.joinmastodon.android.ui.map;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.joinmastodon.android.model.map.MapModels;
import org.joinmastodon.android.ui.map.MapProjection.Entry;
import org.joinmastodon.android.ui.map.MapProjection.Placed;
import org.joinmastodon.android.ui.map.MapProjection.PlacedGroup;

/** No SDK objects or bitmaps here. The budget limits glyphs, never people. */
final class MapClusters{
	static final int MAX_MARKERS=300;
	static final int NORMAL_TARGET=112,LOW_MEMORY_TARGET=48;

	private MapClusters(){}

	record Group(String key,double latitude,double longitude,List<MapModels.Point> members,boolean coincident,
			List<MapModels.Group> overview,long people,boolean approximate){
		boolean single(){ return overview.isEmpty() && members.size()==1; }
		boolean expandList(int zoom,int maximum){ return coincident || zoom>=maximum; }
	}

	private static final class Cell{
		final List<Entry> entries=new ArrayList<>();
		double sumX,sumY;
		long people;
		Entry anchor;
		void add(Entry entry){
			entries.add(entry); people+=entry.weight();
			sumX+=(double)entry.pixel().x()*entry.weight(); sumY+=(double)entry.pixel().y()*entry.weight();
		}
		int x(){ return anchor.pixel().x(); }
		int y(){ return anchor.pixel().y(); }
		void chooseAnchor(){
			// Group cells precede ordinary cells. Anchor a mixed glyph at an actual clickable
			// subcell, never at an invented person or an average across the dateline.
			boolean overview=entries.get(0) instanceof PlacedGroup;
			double best=Double.POSITIVE_INFINITY,x=sumX/people,y=sumY/people;
			for(Entry entry:entries){
				if(overview && entry instanceof Placed) break;
				double dx=entry.pixel().x()-x,dy=entry.pixel().y()-y,distance=dx*dx+dy*dy;
				if(distance<best || distance==best && entry.key().compareTo(anchor.key())<0){ best=distance; anchor=entry; }
			}
		}
		Group group(){
			double lat=anchor.latitude(),lng=anchor.longitude();
			if(entries.size()==1 && anchor instanceof Placed single)
				return new Group("p:"+single.key(),lat,lng,List.of(single.point()),true,List.of(),1,false);
			List<MapModels.Point> members=new ArrayList<>();
			List<MapModels.Group> overview=new ArrayList<>();
			String firstKey=anchor.key();
			boolean same=true,approximate=false;
			if(anchor instanceof PlacedGroup center) overview.add(center.group());
			for(Entry entry:entries){
				if(entry instanceof PlacedGroup group){
					if(entry!=anchor) overview.add(group.group());
					approximate|=group.approximate();
				}else{
					members.add(((Placed)entry).point());
					if(entry.key().compareTo(firstKey)<0) firstKey=entry.key();
				}
				if(entry.latitude()!=lat || entry.longitude()!=lng) same=false;
			}
			String key=overview.isEmpty() ? "c:"+firstKey : "o:"+anchor.key();
			return new Group(key,lat,lng,Collections.unmodifiableList(members),same,Collections.unmodifiableList(overview),people,approximate);
		}
	}

	private static long key(int x,int y){ return ((long)x<<32) | (y&0xffffffffL); }

	static List<Group> group(List<Placed> visible,int diameter,int target){ return group(visible,List.of(),diameter,target); }
	static List<Group> group(List<Placed> visible,List<PlacedGroup> overview,int diameter,int target){
		if(visible.isEmpty() && overview.isEmpty()) return List.of();
		int budget=Math.max(1,Math.min(MAX_MARKERS,target));
		int step=Math.max(1,diameter);
		Map<Long,Cell> cells=new LinkedHashMap<>();
		// Abort over-budget passes early. No truncation: the successful pass visits every entry.
		while(true){
			cells.clear();
			if(fill(cells,overview,step,budget) && fill(cells,visible,step,budget)) break;
			step=step>Integer.MAX_VALUE/2 ? Integer.MAX_VALUE : step*2;
		}
		// People one pixel apart on opposite sides of a grid line should still be tappable.
		Map<Long,Cell> retained=new HashMap<>();
		for(Cell cell:cells.values()){
			// Freeze the actual icon center before merging neighbors. Moving it afterwards
			// can put two icons back on top of each other at a shared cell boundary.
			cell.chooseAnchor();
			int x=cell.x()/step,y=cell.y()/step;
			Cell nearest=null;
			double best=(double)diameter*diameter;
			for(int i=x-1;i<=x+1;i++) for(int j=y-1;j<=y+1;j++){
				Cell other=retained.get(key(i,j));
				if(other==null) continue;
				double dx=cell.x()-other.x(),dy=cell.y()-other.y(),distance=dx*dx+dy*dy;
				if(distance<best){ nearest=other; best=distance; }
			}
			if(nearest==null) retained.put(key(x,y),cell);
			else for(Entry entry:cell.entries) nearest.add(entry);
		}
		List<Group> groups=new ArrayList<>(retained.size());
		for(Cell cell:retained.values()) groups.add(cell.group());
		return groups;
	}
	private static boolean fill(Map<Long,Cell> cells,List<? extends Entry> entries,int step,int budget){
		for(Entry entry:entries){
			long k=key(entry.pixel().x()/step,entry.pixel().y()/step);
			cells.computeIfAbsent(k,ignored->new Cell()).add(entry);
			if(cells.size()>budget) return false;
		}
		return true;
	}
}
