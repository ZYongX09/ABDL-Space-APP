package org.joinmastodon.android.ui.map;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.joinmastodon.android.model.map.MapModels;
import org.joinmastodon.android.ui.map.MapProjection.Placed;

/** No SDK objects or bitmaps here. The budget limits glyphs, never people. */
final class MapClusters{
	static final int MAX_MARKERS=300;
	static final int NORMAL_TARGET=112,LOW_MEMORY_TARGET=48;

	private MapClusters(){}

	record Group(String key,double latitude,double longitude,List<MapModels.Point> members,boolean coincident){
		boolean single(){ return members.size()==1; }
		boolean expandList(int zoom,int maximum){ return coincident || zoom>=maximum; }
	}

	private static final class Cell{
		final List<Placed> entries=new ArrayList<>();
		long sumX,sumY;
		void add(Placed entry){ entries.add(entry); sumX+=entry.pixel().x(); sumY+=entry.pixel().y(); }
		Placed anchor;
		int x(){ return anchor.pixel().x(); }
		int y(){ return anchor.pixel().y(); }
		void chooseAnchor(){
			// Use a real protected location, never jitter a point or average across the dateline.
			double best=Double.POSITIVE_INFINITY;
			double x=(double)sumX/entries.size(),y=(double)sumY/entries.size();
			for(Placed entry:entries){
				double dx=entry.pixel().x()-x,dy=entry.pixel().y()-y,distance=dx*dx+dy*dy;
				if(distance<best || distance==best && entry.point().id.compareTo(anchor.point().id)<0){ best=distance; anchor=entry; }
			}
		}
		Group group(){
			MapModels.Point center=anchor.point();
			if(entries.size()==1) return new Group("p:"+center.id,center.lat,center.lng,List.of(center),true);
			List<MapModels.Point> people=new ArrayList<>(entries.size());
			String firstKey=center.id;
			boolean same=true;
			for(Placed entry:entries){
				MapModels.Point person=entry.point(); people.add(person);
				if(person.id.compareTo(firstKey)<0) firstKey=person.id;
				if(person.lat!=center.lat || person.lng!=center.lng) same=false;
			}
			return new Group("c:"+firstKey,center.lat,center.lng,Collections.unmodifiableList(people),same);
		}
	}

	private static long key(int x,int y){ return ((long)x<<32) | (y&0xffffffffL); }

	static List<Group> group(List<Placed> visible,int diameter,int target){
		if(visible.isEmpty()) return List.of();
		int budget=Math.max(1,Math.min(MAX_MARKERS,target));
		int step=Math.max(1,diameter);
		Map<Long,Cell> cells=new LinkedHashMap<>();
		// Abort over-budget passes early. No truncation: the successful pass visits every point.
		while(true){
			cells.clear();
			for(Placed entry:visible){
				long k=key(entry.pixel().x()/step,entry.pixel().y()/step);
				cells.computeIfAbsent(k,ignored->new Cell()).add(entry);
				if(cells.size()>budget) break;
			}
			if(cells.size()<=budget) break;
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
			else for(Placed entry:cell.entries) nearest.add(entry);
		}
		List<Group> groups=new ArrayList<>(retained.size());
		for(Cell cell:retained.values()) groups.add(cell.group());
		return groups;
	}
}
