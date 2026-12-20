package org.joinmastodon.android.fragments.qqgroups;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.view.View;
import android.view.animation.LinearInterpolator;

import org.joinmastodon.android.GlobalUserPreferences;
import org.joinmastodon.android.security.AppSecurity;

import me.grishka.appkit.utils.V;

public final class QQGroupDetailSkeleton extends View{
	private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
	private final Matrix shift=new Matrix();
	private ValueAnimator animator;
	private LinearGradient shimmer;
	private int background, base, highlight;
	private float phase, band;
	private boolean supplement;

	public QQGroupDetailSkeleton(Context context,AttributeSet attrs){ super(context,attrs); }

	void setSupplement(boolean supplement){ this.supplement=supplement; }

	private int coverHeight(int width){ return Math.round(width/1.8f); }

	void setColors(int background,int base,int highlight){
		this.background=background;
		this.base=base;
		this.highlight=highlight;
		updateGradient();
	}

	@Override protected void onMeasure(int widthSpec,int heightSpec){
		int width=resolveSize(V.dp(360),widthSpec);
		setMeasuredDimension(width,resolveSize(supplement ? V.dp(116) : coverHeight(width)+V.dp(390),heightSpec));
	}

	@Override protected void onSizeChanged(int w,int h,int oldW,int oldH){
		updateGradient();
		updateAnimation();
	}

	private void updateGradient(){
		band=Math.max(V.dp(72),getWidth()*.45f);
		shimmer=new LinearGradient(0,0,band,0,new int[]{base,highlight,base},null,Shader.TileMode.CLAMP);
		invalidate();
	}

	@Override protected void onDraw(Canvas canvas){
		canvas.drawColor(background);
		int save=canvas.save();
		if(getLayoutDirection()==LAYOUT_DIRECTION_RTL){ canvas.translate(getWidth(),0); canvas.scale(-1,1); }
		paint.setColor(base);
		if(animator==null) paint.setShader(null);
		else{
			shift.setTranslate(-band+(getWidth()+band)*phase,0);
			shimmer.setLocalMatrix(shift);
			paint.setShader(shimmer);
		}
		float width=getWidth(),inset=V.dp(16),start=V.dp(120);
		float y=0;
		if(!supplement){
			int cover=coverHeight(getWidth());
			float row=cover+V.dp(16);
			canvas.drawRect(0,0,width,cover,paint);
			canvas.drawCircle(V.dp(60),row+V.dp(44),V.dp(44),paint);
			bar(canvas,start,row+V.dp(21),(width-start-inset)*.85f,16);
			bar(canvas,start,row+V.dp(50),(width-start-inset)*.92f,10);
			bar(canvas,inset,row+V.dp(110),(width-inset*2)*.95f,12);
			bar(canvas,inset,row+V.dp(134),(width-inset*2)*.75f,12);
			for(int i=0;i<3;i++) bar(canvas,inset+i*V.dp(55),row+V.dp(164),V.dp(45),16);
			bar(canvas,inset,row+V.dp(194),V.dp(114),8);
			y=row+V.dp(224);
		}
		float tile=(width-2*inset-V.dp(4))/3;
		bar(canvas,inset,y+V.dp(10),V.dp(66),12);
		for(int i=0;i<3;i++) bar(canvas,inset+i*(tile+V.dp(2)),y+V.dp(34),tile,58);
		if(!supplement) bar(canvas,inset,y+V.dp(121),(width-2*inset)*.84f,12);
		canvas.restoreToCount(save);
	}

	private void bar(Canvas canvas,float x,float y,float width,int height){
		if(width>0) canvas.drawRoundRect(x,y,x+width,y+V.dp(height),V.dp(5),V.dp(5),paint);
	}

	private boolean canAnimate(){
		return isAttachedToWindow() && isShown() && hasWindowFocus() && getWindowVisibility()==VISIBLE && getWidth()>0
				&& !AppSecurity.isLocked() && !GlobalUserPreferences.reduceMotion && ValueAnimator.areAnimatorsEnabled();
	}

	private void updateAnimation(){
		if(!canAnimate()){ stopAnimation(); return; }
		if(animator!=null) return;
		animator=ValueAnimator.ofFloat(0,1);
		animator.setInterpolator(new LinearInterpolator());
		animator.setDuration(1450);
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
		ValueAnimator previous=animator;
		animator=null;
		previous.removeAllUpdateListeners();
		previous.cancel();
		invalidate();
	}

	@Override protected void onAttachedToWindow(){ super.onAttachedToWindow(); updateAnimation(); }
	@Override protected void onDetachedFromWindow(){ stopAnimation(); super.onDetachedFromWindow(); }
	@Override public void onWindowFocusChanged(boolean focused){ super.onWindowFocusChanged(focused); updateAnimation(); }
	@Override public void onVisibilityAggregated(boolean visible){ super.onVisibilityAggregated(visible); if(visible) updateAnimation(); else stopAnimation(); }
}
