package org.joinmastodon.android.fragments;

import android.view.View;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import org.joinmastodon.android.R;
import org.joinmastodon.android.ui.displayitems.GapStatusDisplayItem;

import java.util.HashSet;

/** A gap's direction belongs to its current visit to the viewport, not to the entire feed. */
final class HomeTimelineGaps extends RecyclerView.OnScrollListener implements RecyclerView.OnChildAttachStateChangeListener{
	private HashSet<GapStatusDisplayItem> previous=new HashSet<>(), visible=new HashSet<>();

	@Override public void onScrolled(@NonNull RecyclerView list,int dx,int dy){
		for(int i=0,n=list.getChildCount();i<n;i++){
			View child=list.getChildAt(i);
			if(child.getBottom()<=0 || child.getTop()>=list.getHeight()) continue;
			if(!(list.getChildViewHolder(child) instanceof GapStatusDisplayItem.Holder holder)) continue;
			GapStatusDisplayItem gap=holder.getItem();
			if(gap==null || holder.getAbsoluteAdapterPosition()==RecyclerView.NO_POSITION) continue;
			if(!gap.visible){
				gap.visible=true;
				gap.enteredFromTop=child.getTop()<list.getHeight()/2;
				holder.text.setText(gap.enteredFromTop ? R.string.load_missing_posts_above : R.string.load_missing_posts_below);
			}
			previous.remove(gap);
			visible.add(gap);
		}
		for(GapStatusDisplayItem gap:previous) gap.visible=false;
		previous.clear();
		HashSet<GapStatusDisplayItem> reuse=previous;
		previous=visible; visible=reuse;
	}

	@Override public void onChildViewAttachedToWindow(@NonNull View view){}

	@Override public void onChildViewDetachedFromWindow(@NonNull View view){
		if(view.getParent() instanceof RecyclerView list && list.getChildViewHolder(view) instanceof GapStatusDisplayItem.Holder holder){
			GapStatusDisplayItem gap=holder.getItem();
			if(gap!=null && previous.remove(gap)) gap.visible=false;
		}
	}

	void reset(){
		for(GapStatusDisplayItem gap:previous) gap.visible=false;
		previous.clear();
	}
}
