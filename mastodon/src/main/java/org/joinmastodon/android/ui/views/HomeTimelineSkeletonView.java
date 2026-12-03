package org.joinmastodon.android.ui.views;

import android.animation.ValueAnimator;
import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.view.View;
import android.view.animation.LinearInterpolator;

import org.joinmastodon.android.GlobalUserPreferences;
import org.joinmastodon.android.R;
import org.joinmastodon.android.security.AppSecurity;
import org.joinmastodon.android.ui.utils.UiUtils;

/** Decorative home placeholders; no adapter rows, offscreen buffers or per-frame allocations. */
public final class HomeTimelineSkeletonView extends View{
	private static final int MAX_ROWS=8;
	private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
	private final Paint divider=new Paint();
	private final Matrix shift=new Matrix();
	private LinearGradient sweep;
	private ValueAnimator animator;
	private float phase, band;
	private boolean exposed;
	private int baseColor, topInset, bottomInset;

	public HomeTimelineSkeletonView(Context context, AttributeSet attrs){
		super(context,attrs);
		setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
		setAccessibilityLiveRegion(ACCESSIBILITY_LIVE_REGION_POLITE);
		setContentDescription(context.getString(R.string.loading));
		updateColors();
	}

	public void setPresentation(boolean loading, boolean exposed){
		this.exposed=exposed;
		setVisibility(loading ? VISIBLE : GONE);
		updateAnimation();
	}

	public void setContentInsets(int top,int bottom){
		if(top==topInset && bottom==bottomInset) return;
		topInset=top;
		bottomInset=bottom;
		invalidate();
	}

	private float dp(float value){ return value*getResources().getDisplayMetrics().density; }

	private void updateColors(){
		int surface=UiUtils.getThemeColor(getContext(),R.attr.colorM3Surface);
		int ink=UiUtils.getThemeColor(getContext(),R.attr.colorM3OnSurface);
		baseColor=UiUtils.alphaBlendColors(surface,ink,.105f);
		divider.setColor(UiUtils.alphaBlendColors(surface,ink,.075f));
		int highlight=UiUtils.alphaBlendColors(surface,ink,.034f);
		band=Math.max(dp(84),getWidth()*.45f);
		sweep=new LinearGradient(0,0,band,0,new int[]{baseColor,highlight,baseColor},null,Shader.TileMode.CLAMP);
		invalidate();
	}

	@Override protected void onDraw(Canvas canvas){
		int save=canvas.save();
		try{
			float bottom=getHeight()-bottomInset;
			float rowTop=topInset+dp(14), right=getWidth()-dp(16), start=dp(72);
			if(right<=start || bottom<=rowTop) return;
			canvas.clipRect(0,topInset,getWidth(),bottom);
			if(getLayoutDirection()==LAYOUT_DIRECTION_RTL){ canvas.translate(getWidth(),0); canvas.scale(-1,1); }
			paint.setColor(baseColor);
			if(animator!=null && sweep!=null){
				shift.setTranslate(-band+(getWidth()+band)*phase,0);
					sweep.setLocalMatrix(shift);
				paint.setShader(sweep);
			}else paint.setShader(null);
			float width=right-start, rowHeight=dp(120);
			for(int i=0;i<MAX_ROWS && rowTop<bottom;i++,rowTop+=rowHeight){
				canvas.drawCircle(dp(36),rowTop+dp(20),dp(20),paint);
				bar(canvas,start,rowTop+dp(4),Math.min(width,dp(i%2==0 ? 100 : 83)),11);
				bar(canvas,start,rowTop+dp(22),Math.min(width,dp(60)),8);
				bar(canvas,start,rowTop+dp(44),width*.95f,10);
				bar(canvas,start,rowTop+dp(62),width*(i%2==0 ? .85f : .66f),10);
				bar(canvas,start,rowTop+dp(80),width*(i%3==1 ? .66f : .48f),10);
				float line=rowTop+dp(105);
				canvas.drawRect(dp(16),line,right,line+Math.max(1f,dp(.5f)),divider);
			}
		}finally{ canvas.restoreToCount(save); }
	}

	private void bar(Canvas canvas,float left,float top,float width,float heightDp){
		canvas.drawRoundRect(left,top,left+width,top+dp(heightDp),dp(5),dp(5),paint);
	}

	private boolean canAnimate(){
		return exposed && isAttachedToWindow() && isShown() && hasWindowFocus() && getWindowVisibility()==VISIBLE
				&& getWidth()>0 && getHeight()>0 && !AppSecurity.isLocked()
				&& !GlobalUserPreferences.reduceMotion && ValueAnimator.areAnimatorsEnabled();
	}

	private void updateAnimation(){
		if(!canAnimate()){ stopAnimation(); return; }
		if(animator!=null) return;
		animator=ValueAnimator.ofFloat(0,1);
		animator.setDuration(1400);
		animator.setInterpolator(new LinearInterpolator());
		animator.setRepeatCount(ValueAnimator.INFINITE);
		animator.addUpdateListener(value->{
			if(!canAnimate()){ stopAnimation(); return; }
			phase=value.getAnimatedFraction();
			invalidate();
		});
		animator.start();
	}

	private void stopAnimation(){
		if(animator==null) return;
		ValueAnimator old=animator;
		animator=null;
		old.removeAllUpdateListeners();
		old.cancel();
		invalidate();
	}

	@Override protected void onSizeChanged(int w,int h,int oldw,int oldh){ super.onSizeChanged(w,h,oldw,oldh); updateColors(); updateAnimation(); }
	@Override protected void onConfigurationChanged(Configuration config){ super.onConfigurationChanged(config); updateColors(); updateAnimation(); }
	@Override protected void onAttachedToWindow(){ super.onAttachedToWindow(); updateAnimation(); }
	@Override protected void onDetachedFromWindow(){ stopAnimation(); super.onDetachedFromWindow(); }
	@Override public void onWindowFocusChanged(boolean focused){ super.onWindowFocusChanged(focused); updateAnimation(); }
	@Override public void onVisibilityAggregated(boolean visible){ super.onVisibilityAggregated(visible); if(visible) updateAnimation(); else stopAnimation(); }
}
