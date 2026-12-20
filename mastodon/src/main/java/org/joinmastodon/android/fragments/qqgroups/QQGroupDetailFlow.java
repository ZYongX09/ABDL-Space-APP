package org.joinmastodon.android.fragments.qqgroups;

import android.content.Context;
import android.util.AttributeSet;
import android.view.View;
import android.view.ViewGroup;

import me.grishka.appkit.utils.V;

/** The count, group number and copy action share one row only when all three fit. */
public final class QQGroupDetailFlow extends ViewGroup{
	private final int gap=V.dp(5);

	public QQGroupDetailFlow(Context context,AttributeSet attrs){ super(context,attrs); }

	@Override protected void onMeasure(int widthSpec,int heightSpec){
		int max=MeasureSpec.getMode(widthSpec)==MeasureSpec.UNSPECIFIED ? Integer.MAX_VALUE : MeasureSpec.getSize(widthSpec);
		int lineWidth=0,lineHeight=0,height=0,width=0;
		for(int i=0;i<getChildCount();i++){
			View item=getChildAt(i);
			if(item.getVisibility()==GONE) continue;
			measureChild(item,widthSpec,MeasureSpec.makeMeasureSpec(0,MeasureSpec.UNSPECIFIED));
			if(lineWidth>0 && lineWidth+gap+item.getMeasuredWidth()>max){
				height+=lineHeight+gap;
				lineHeight=lineWidth=0;
			}
			lineWidth+=(lineWidth>0 ? gap : 0)+item.getMeasuredWidth();
			lineHeight=Math.max(lineHeight,item.getMeasuredHeight());
			width=Math.max(width,lineWidth);
		}
		setMeasuredDimension(resolveSize(width,widthSpec),resolveSize(height+lineHeight,heightSpec));
	}

	@Override protected void onLayout(boolean changed,int left,int top,int right,int bottom){
		boolean rtl=getLayoutDirection()==LAYOUT_DIRECTION_RTL;
		int y=0;
		for(int start=0;start<getChildCount();){
			int end=start,width=0,height=0;
			while(end<getChildCount()){
				View child=getChildAt(end);
				if(child.getVisibility()==GONE){ end++; continue; }
				if(width>0 && width+gap+child.getMeasuredWidth()>getWidth()) break;
				width+=(width>0 ? gap : 0)+child.getMeasuredWidth();
				height=Math.max(height,child.getMeasuredHeight());
				end++;
			}
			int offset=0;
			for(int i=start;i<end;i++){
				View child=getChildAt(i);
				if(child.getVisibility()==GONE) continue;
				int w=child.getMeasuredWidth(),h=child.getMeasuredHeight();
				int x=rtl ? getWidth()-offset-w : offset, rowTop=y+(height-h)/2;
				child.layout(x,rowTop,x+w,rowTop+h);
				offset+=w+gap;
			}
			y+=height+gap;
			start=end;
		}
	}
}
