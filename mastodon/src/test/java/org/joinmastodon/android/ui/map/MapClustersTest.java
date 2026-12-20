package org.joinmastodon.android.ui.map;

import org.joinmastodon.android.model.map.MapModels;
import org.joinmastodon.android.ui.map.MapProjection.Pixel;
import org.joinmastodon.android.ui.map.MapProjection.Placed;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.Assert.*;

public class MapClustersTest{
	private Placed entry(int i,int x,int y){
		MapModels.Point person=new MapModels.Point(); person.id="p:"+i; person.anonymous=i%2==0;
		person.lat=20+y/100000d; person.lng=115+x/100000d;
		return new Placed(person,new Pixel(x,y));
	}
	@Test public void markerBudgetIsNeverAPeopleLimit(){
		for(int size:new int[]{0,1,99,100,101,137,299,300,301,1000,10000}){
			List<Placed> entries=new ArrayList<>();
			for(int i=0;i<size;i++) entries.add(entry(i,(i%100)*90,(i/100)*90));
			for(int budget:new int[]{48,112,300,1000}){
				var groups=MapClusters.group(entries,48,budget);
				assertTrue(groups.size()<=Math.min(budget,300));
				Set<MapModels.Point> members=new HashSet<>(); Set<String> keys=new HashSet<>();
				for(var group:groups){
					assertTrue(keys.add(group.key()));
					for(var member:group.members()) assertTrue(members.add(member));
				}
				assertEquals(size,members.size());
				for(var entry:entries) assertTrue(members.contains(entry.point()));
			}
		}
	}
	@Test public void overlappingNeighborsAcrossAGridLineZoomUntilMaximum(){
		var a=entry(1,47,25); var b=entry(2,48,25); var far=entry(3,333,240);
		var groups=MapClusters.group(List.of(a,b,far),48,112);
		assertEquals(2,groups.size());
		var overlap=groups.stream().filter(g->!g.single()).findFirst().orElseThrow();
		assertFalse(overlap.expandList(12,20)); assertTrue(overlap.expandList(20,20));
		assertTrue(overlap.members().containsAll(List.of(a.point(),b.point())));
		assertTrue(groups.stream().anyMatch(g->g.single() && g.members().get(0)==far.point()));
	}
	@Test public void weightedSubcellsAndPeopleShareOneBudgetAndHaveDistinctCollisionFreeAnchors(){
		List<Placed> points=new ArrayList<>(); List<MapProjection.PlacedGroup> areas=new ArrayList<>();
		for(int i=0;i<256;i++){
			int x=i%16*96+47,y=i/16*96+24;
			points.add(entry(i,x+1,y));
			MapModels.Group group=new MapModels.Group(); group.key="12/"+(5000+i)+"/2500"; group.count=Integer.MAX_VALUE;
			group.lat=20+y/100000d; group.lng=115+x/100000d;
			areas.add(new MapProjection.PlacedGroup(group,new Pixel(x,y),i==0));
		}
		for(int budget:new int[]{MapClusters.NORMAL_TARGET,MapClusters.LOW_MEMORY_TARGET}){
			var groups=MapClusters.group(points,areas,48,budget); assertTrue(groups.size()<=budget);
			Set<MapModels.Group> seen=new HashSet<>(); Set<MapModels.Point> members=new HashSet<>();
			long people=0; int clipped=0;
			for(var group:groups){
				assertFalse(group.single()); people+=group.people(); if(group.approximate()) clipped++;
				for(var area:group.overview()) assertTrue(seen.add(area));
				for(var member:group.members()) assertTrue(members.add(member));
				if(!group.overview().isEmpty()){
					assertEquals(group.latitude(),group.overview().get(0).lat,0);
					assertEquals(group.longitude(),group.overview().get(0).lng,0);
				}
				for(var other:groups) if(group!=other) assertTrue(Math.hypot(group.latitude()-other.latitude(),group.longitude()-other.longitude())*100000>=47.999);
			}
			assertEquals(256,seen.size()); assertEquals(256,members.size()); assertEquals(1,clipped);
			assertEquals(256L*(Integer.MAX_VALUE+1L),people);
		}
	}
	@Test public void identicalProtectedLocationsAlwaysExpandAndNeverJitter(){
		List<Placed> entries=new ArrayList<>();
		for(int i=0;i<1000;i++) entries.add(entry(i,10,15));
		var group=MapClusters.group(entries,48,112).get(0);
		assertTrue(group.expandList(4,20)); assertEquals(1000,group.members().size());
		assertEquals(entries.get(0).point().lat,group.latitude(),0); assertEquals(entries.get(0).point().lng,group.longitude(),0);
		assertSame(entries.get(999).point(),group.members().get(999));
		Collections.reverse(entries); assertEquals(group.key(),MapClusters.group(entries,48,112).get(0).key());
		try{ group.members().clear(); fail("Mutable SDK click payload"); }catch(UnsupportedOperationException expected){}
	}
}
