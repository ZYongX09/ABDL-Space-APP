package org.joinmastodon.android.fragments;

import android.app.Activity;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import org.joinmastodon.android.CompatibilityTestApplication;
import org.joinmastodon.android.R;
import org.joinmastodon.android.ui.displayitems.GapStatusDisplayItem;
import org.joinmastodon.android.ui.displayitems.StatusDisplayItem;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=28,application=CompatibilityTestApplication.class,qualifiers="en-w320dp-h720dp-mdpi")
public class HomeTimelineGapsTest{
	@Test public void visibleGapStateDoesNotDependOnTheNumberOfLoadedRows(){
		int visitsShort=exercise(100), visitsLong=exercise(1000);
		assertEquals(visitsShort,visitsLong);
		assertTrue(visitsLong<12);
	}

	private int exercise(int size){
		try(var controller=Robolectric.buildActivity(Activity.class)){
			Activity activity=controller.get();
			activity.setTheme(R.style.Theme_Mastodon_Light);
			controller.setup();
			RecyclerView list=new RecyclerView(activity);
			LinearLayoutManager manager=new LinearLayoutManager(activity);
			list.setLayoutManager(manager);
			list.setItemAnimator(null);
			var callbacks=new StatusDisplayItem.NoOpCallbacks(activity);
			GapStatusDisplayItem first=new GapStatusDisplayItem("first",callbacks,activity);
			GapStatusDisplayItem later=new GapStatusDisplayItem("later",callbacks,activity);
			list.setAdapter(new RecyclerView.Adapter<GapStatusDisplayItem.Holder>(){
				@Override public int getItemCount(){ return size; }
				@NonNull @Override public GapStatusDisplayItem.Holder onCreateViewHolder(@NonNull ViewGroup parent,int type){
					var holder=new GapStatusDisplayItem.Holder(activity,parent);
					holder.itemView.setLayoutParams(new RecyclerView.LayoutParams(-1,100));
					return holder;
				}
				@Override public void onBindViewHolder(@NonNull GapStatusDisplayItem.Holder holder,int position){
					holder.bind(position==0 ? first : position==4 ? later : new GapStatusDisplayItem("other",callbacks,activity));
				}
			});
			activity.setContentView(list);
			HomeTimelineGaps tracker=new HomeTimelineGaps();
			list.addOnChildAttachStateChangeListener(tracker);
			layout(list);
			tracker.onScrolled(list,0,0);
			assertTrue(first.visible);
			assertTrue(first.enteredFromTop);
			assertFalse(later.visible);
			int count=list.getChildCount();
			manager.scrollToPositionWithOffset(2,0);
			layout(list);
			tracker.onScrolled(list,0,1);
			assertFalse(first.visible);
			assertTrue(later.visible);
			assertFalse(later.enteredFromTop);
			tracker.reset();
			assertFalse(later.visible);
			return count;
		}
	}

	private static void layout(RecyclerView list){
		list.measure(View.MeasureSpec.makeMeasureSpec(320,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(300,View.MeasureSpec.EXACTLY));
		list.layout(0,0,320,300);
	}
}
