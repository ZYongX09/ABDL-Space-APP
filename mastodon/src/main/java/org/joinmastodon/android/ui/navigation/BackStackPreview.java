package org.joinmastodon.android.ui.navigation;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.RenderNode;
import android.os.Build;
import android.view.SurfaceView;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.ViewTreeObserver;
import android.webkit.WebView;
import android.widget.FrameLayout;

import androidx.annotation.DoNotInline;
import androidx.annotation.RequiresApi;

import org.joinmastodon.android.R;
import org.joinmastodon.android.ui.utils.UiUtils;

import java.util.function.BooleanSupplier;

import me.grishka.appkit.utils.CubicBezierInterpolator;

/** A retained, permitted destination under the current page. AppKit alone shows and pops fragments. */
final class BackStackPreview{
	private interface Frame{ void draw(Canvas canvas); }
	private static final int MAX_PIXELS=512*1024;
	private static final float MAX_SHRINK=.10f;
	private static final int SCRIM_ALPHA=64;
	private final FrameLayout parent, outgoing, previous;
	private final View previousView, previewLayer, scrim;
	private final BooleanSupplier allowed;
	private final Runnable invalidated;
	private final float initialX, initialY, initialScaleX, initialScaleY, initialPivotX, initialPivotY, initialAlpha;
	private final ViewOutlineProvider initialOutline;
	private final boolean initialClipToOutline, initialPivotExplicit, fromLeft;
	private final int width, height, parentWidth, parentHeight, previousWidth, previousHeight, previousLeft, previousTop;
	private final float startY, edgeInset, cornerRadius;
	private final ViewTreeObserver observer;
	private final ViewTreeObserver.OnPreDrawListener preDraw=this::onPreDraw;
	private Frame frame;
	private float progress, touchY;
	private boolean closed, committing;

	static BackStackPreview begin(FrameLayout parent,FrameLayout outgoing,FrameLayout previous,View previousView,
			boolean fromLeft,float startY,BooleanSupplier allowed,Runnable invalidated){
		if(previous.getParent()!=parent || outgoing.getParent()!=parent || !outgoing.isShown()
				|| parent.getWidth()<=0 || parent.getHeight()<=0 || outgoing.getWidth()<=0 || outgoing.getHeight()<=0
				// Hidden wrappers keep their last bounds and may not have been measured after a resize.
				|| previous.getWidth()!=outgoing.getWidth() || previous.getHeight()!=outgoing.getHeight()
				|| previousView==null || previousView.getParent()!=previous || !previousView.isAttachedToWindow()
				|| previousView.getWidth()<=0 || previousView.getHeight()<=0 || !allowed.getAsBoolean()
				|| hasExternalSurface(outgoing) || hasExternalSurface(previousView)) return null;
		Frame frame;
		try{
			frame=Build.VERSION.SDK_INT>=29 && parent.isHardwareAccelerated() ? Api29.capture(previousView) : captureSoftware(previousView);
		}catch(RuntimeException | OutOfMemoryError unavailable){
			// Do not start a motion that would reveal only a placeholder.
			return null;
		}
		if(frame==null || !allowed.getAsBoolean()) return null;
		return new BackStackPreview(parent,outgoing,previous,previousView,frame,fromLeft,startY,allowed,invalidated);
	}

	private static Frame captureSoftware(View view){
		int width=view.getWidth(), height=view.getHeight();
		double scale=Math.min(1,Math.sqrt((double)MAX_PIXELS / ((long)width * height)));
		Bitmap bitmap=Bitmap.createBitmap(Math.max(1,(int)(width*scale)),Math.max(1,(int)(height*scale)),Bitmap.Config.ARGB_8888);
		boolean captured=false;
		try{
			Canvas canvas=new Canvas(bitmap);
			canvas.scale((float)bitmap.getWidth()/width,(float)bitmap.getHeight()/height);
			view.draw(canvas);
			Paint paint=new Paint(Paint.FILTER_BITMAP_FLAG);
			android.graphics.Rect bounds=new android.graphics.Rect(0,0,width,height);
			Frame frame=target->target.drawBitmap(bitmap,null,bounds,paint);
			captured=true;
			return frame;
		}finally{ if(!captured) bitmap.recycle(); }
	}

	@RequiresApi(28)
	private static final class Api28{
		@DoNotInline static boolean isPivotSet(View view){ return view.isPivotSet(); }
		@DoNotInline static void resetPivot(View view){ view.resetPivot(); }
	}

	@RequiresApi(29)
	private static final class Api29{
		@DoNotInline static Frame capture(View view){
			RenderNode page=new RenderNode("Back destination");
			page.setPosition(0,0,view.getWidth(),view.getHeight());
			Canvas recording=page.beginRecording();
			try{ view.draw(recording); }
			finally{ page.endRecording(); }
			if(!page.hasDisplayList()) return null;
			return canvas->{ if(canvas.isHardwareAccelerated()) canvas.drawRenderNode(page); };
		}
	}

	private static boolean hasExternalSurface(View view){
		if(view instanceof SurfaceView || view instanceof TextureView || view instanceof WebView) return true;
		if(view instanceof ViewGroup group){
			for(int i=0;i<group.getChildCount();i++){
				View child=group.getChildAt(i);
				if(child.getVisibility()==View.VISIBLE && hasExternalSurface(child)) return true;
			}
		}
		return false;
	}

	private BackStackPreview(FrameLayout parent,FrameLayout outgoing,FrameLayout previous,View previousView,Frame frame,
			boolean fromLeft,float startY,BooleanSupplier allowed,Runnable invalidated){
		this.parent=parent; this.outgoing=outgoing; this.previous=previous; this.previousView=previousView; this.frame=frame;
		this.allowed=allowed; this.invalidated=invalidated; this.fromLeft=fromLeft;
		this.startY=Float.isFinite(startY) ? startY : 0;
		touchY=this.startY;
		width=outgoing.getWidth(); height=outgoing.getHeight();
		parentWidth=parent.getWidth(); parentHeight=parent.getHeight();
		float density=parent.getResources().getDisplayMetrics().density;
		edgeInset=8*density; cornerRadius=28*density;
		initialX=outgoing.getTranslationX(); initialY=outgoing.getTranslationY();
		initialScaleX=outgoing.getScaleX(); initialScaleY=outgoing.getScaleY();
		initialPivotX=outgoing.getPivotX(); initialPivotY=outgoing.getPivotY();
		initialPivotExplicit=Build.VERSION.SDK_INT<28 || Api28.isPivotSet(outgoing);
		initialOutline=outgoing.getOutlineProvider(); initialClipToOutline=outgoing.getClipToOutline();
		initialAlpha=outgoing.getAlpha();
		previousWidth=previousView.getWidth(); previousHeight=previousView.getHeight();
		previousLeft=previous.getLeft()+previousView.getLeft(); previousTop=previous.getTop()+previousView.getTop();
		int surfaceColor=UiUtils.getThemeColor(parent.getContext(),R.attr.colorM3Surface)|0xff000000;
		previewLayer=new View(parent.getContext()){
			@Override protected void onDraw(Canvas canvas){
				if(closed || committing || BackStackPreview.this.frame==null || !isCurrent()) return;
				canvas.drawColor(surfaceColor);
				int save=canvas.save();
				try{
					canvas.translate(previousLeft,previousTop);
					BackStackPreview.this.frame.draw(canvas);
				}finally{ canvas.restoreToCount(save); }
			}
		};
		scrim=new View(parent.getContext());
		scrim.setBackgroundColor(Color.argb(SCRIM_ALPHA,0,0,0));
		prepareLayer(previewLayer);
		prepareLayer(scrim);
		previewLayer.setVisibility(View.INVISIBLE);
		scrim.setVisibility(View.INVISIBLE);
		// AppKit's FragmentStackContainer paints children in reverse index order.
		int index=parent.indexOfChild(outgoing);
		parent.addView(scrim,index+1,new FrameLayout.LayoutParams(-1,-1));
		parent.addView(previewLayer,index+2,new FrameLayout.LayoutParams(-1,-1));
		// A gesture can start between traversals. Both decoration views already know their bounds.
		layoutLayer(previewLayer);
		layoutLayer(scrim);
		observer=parent.getViewTreeObserver();
		observer.addOnPreDrawListener(preDraw);
	}

	private void prepareLayer(View layer){
		layer.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
		layer.setSaveEnabled(false);
		layer.setFocusable(false);
		layer.setClickable(false);
		layer.setTranslationZ(outgoing.getZ());
	}

	private void layoutLayer(View layer){
		layer.measure(View.MeasureSpec.makeMeasureSpec(parentWidth,View.MeasureSpec.EXACTLY),
				View.MeasureSpec.makeMeasureSpec(parentHeight,View.MeasureSpec.EXACTLY));
		layer.layout(0,0,parentWidth,parentHeight);
	}

	private boolean isCurrent(){
		return !closed && outgoing.getParent()==parent && outgoing.isShown() && previous.getParent()==parent
				&& previousView.getParent()==previous && previousView.isAttachedToWindow()
				&& previousView.getWidth()==previousWidth && previousView.getHeight()==previousHeight
				&& previous.getLeft()+previousView.getLeft()==previousLeft && previous.getTop()+previousView.getTop()==previousTop
				&& outgoing.getWidth()==width && outgoing.getHeight()==height
				&& parent.getWidth()==parentWidth && parent.getHeight()==parentHeight && allowed.getAsBoolean();
	}

	void progress(float value,float y){
		if(closed || committing) return;
		if(!isCurrent()){ invalidated.run(); return; }
		progress=finiteFraction(value);
		touchY=Float.isFinite(y) ? y : startY;
		if(progress<=0f){
			restoreOutgoing();
			previewLayer.setVisibility(View.INVISIBLE);
			scrim.setVisibility(View.INVISIBLE);
			return;
		}
		previewLayer.setVisibility(View.VISIBLE);
		scrim.setVisibility(View.VISIBLE);
		float scale=1f-MAX_SHRINK*progress;
		float dx=Math.max(0,width*(1f-scale)/2f-edgeInset*progress);
		float fingerDelta=Math.max(-1f,Math.min(1f,(touchY-startY)/height));
		float dy=Math.max(0,height*MAX_SHRINK/2f-edgeInset)*fingerDelta*Math.min(3f*progress,1f);
		outgoing.setPivotX(width/2f);
		outgoing.setPivotY(height/2f);
		outgoing.setScaleX(initialScaleX*scale);
		outgoing.setScaleY(initialScaleY*scale);
		outgoing.setTranslationX(initialX+(fromLeft ? dx : -dx));
		outgoing.setTranslationY(initialY+dy);
		if(outgoing.getOutlineProvider()!=roundedOutline){
			outgoing.setOutlineProvider(roundedOutline);
			outgoing.setClipToOutline(true);
		}
		outgoing.invalidateOutline();
	}

	private final ViewOutlineProvider roundedOutline=new ViewOutlineProvider(){
		@Override public void getOutline(View view,Outline outline){
			outline.setRoundRect(0,0,view.getWidth(),view.getHeight(),cornerRadius*progress);
		}
	};

	private static float finiteFraction(float value){ return Float.isFinite(value) ? Math.max(0f,Math.min(1f,value)) : 0f; }

	private boolean onPreDraw(){
		if(!committing && !isCurrent()) invalidated.run();
		return true;
	}

	boolean isValid(){ return isCurrent(); }
	boolean hasVisualProgress(){ return progress>0f && !closed; }

	Animator handOff(View restored,View exiting){
		if(!hasVisualProgress() || committing || restored!=previous || exiting!=outgoing) return null;
		committing=true;
		// AppKit made the real destination visible before this hook. The same-size frame can
		// disappear now; keep only the scrim between the actual destination and the exiting page.
		parent.removeView(previewLayer);
		frame=null;
		ValueAnimator animation=ValueAnimator.ofFloat(1f,0f);
		animation.setDuration(160);
		animation.setInterpolator(CubicBezierInterpolator.DEFAULT);
		animation.addUpdateListener(value->{
			float fade=(float)value.getAnimatedValue();
			scrim.setAlpha(fade);
			outgoing.setAlpha(initialAlpha*fade);
		});
		animation.addListener(new AnimatorListenerAdapter(){
			@Override public void onAnimationEnd(Animator animator){ close(); }
		});
		return animation;
	}

	private void restoreOutgoing(){
		outgoing.setTranslationX(initialX); outgoing.setTranslationY(initialY);
		outgoing.setScaleX(initialScaleX); outgoing.setScaleY(initialScaleY);
		if(!initialPivotExplicit && Build.VERSION.SDK_INT>=28) Api28.resetPivot(outgoing);
		else{ outgoing.setPivotX(initialPivotX); outgoing.setPivotY(initialPivotY); }
		outgoing.setClipToOutline(initialClipToOutline); outgoing.setOutlineProvider(initialOutline);
		outgoing.setAlpha(initialAlpha);
	}

	void close(){
		if(closed) return;
		closed=true;
		if(observer.isAlive()) observer.removeOnPreDrawListener(preDraw);
		parent.removeView(previewLayer);
		parent.removeView(scrim);
		restoreOutgoing();
		// A queued hardware frame may still hold the old recording.
		frame=null;
		parent.invalidate();
	}
}
