package org.joinmastodon.android.ui.navigation;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RenderNode;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.view.SurfaceView;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.webkit.WebView;
import android.widget.FrameLayout;

import androidx.annotation.DoNotInline;
import androidx.annotation.RequiresApi;

import org.joinmastodon.android.R;
import org.joinmastodon.android.ui.utils.UiUtils;

import java.util.function.BooleanSupplier;

/** Move the current page; a permitted drawing of the hidden page is optional. */
final class BackStackPreview{
	record Commit(View outgoing,View previous,float translation,float endX,float progress){}
	private interface Frame{ void draw(Canvas canvas, Rect bounds); }
	private static final int MAX_PIXELS=512*1024;
	private final FrameLayout parent, outgoing, previous;
	private final View previousView;
	private final int surfaceColor;
	private final Rect snapshotBounds=new Rect();
	private final BooleanSupplier allowed, canPreviewContent;
	private final Runnable invalidated;
	private final float initialX, distance;
	private final Drawable layer;
	private final ViewTreeObserver observer;
	private final ViewTreeObserver.OnPreDrawListener preDraw=this::onPreDraw;
	private Frame frame;
	private boolean captureAttempted, contentAdmitted, closed;
	private float progress;

	static BackStackPreview begin(FrameLayout parent,FrameLayout outgoing,FrameLayout previous,View previousView,
			boolean fromLeft,BooleanSupplier allowed,BooleanSupplier canPreviewContent,Runnable invalidated){
		if(previous.getParent()!=parent || outgoing.getParent()!=parent || !outgoing.isShown()
				|| outgoing.getWidth()<=0 || outgoing.getHeight()<=0 || !allowed.getAsBoolean() || hasExternalSurface(outgoing)) return null;
		return new BackStackPreview(parent,outgoing,previous,previousView,fromLeft,allowed,canPreviewContent,invalidated);
	}

	private void capture(Canvas canvas){
		captureAttempted=true;
		if(!contentAdmitted || !canPreviewContent.getAsBoolean() || previousView==null || !previousView.isAttachedToWindow()
				|| previousView.getWidth()<=0 || previousView.getHeight()<=0 || hasExternalSurface(previousView)) return;
		int left=previous.getLeft()+previousView.getLeft(), top=previous.getTop()+previousView.getTop();
		snapshotBounds.set(left,top,left+previousView.getWidth(),top+previousView.getHeight());
		try{
			// Use the same rendering path as the window. Do not show the Fragment or read the window back.
			frame=Build.VERSION.SDK_INT>=29 && canvas.isHardwareAccelerated() ? Api29.capture(previousView) : captureSoftware(previousView);
		}catch(RuntimeException | OutOfMemoryError unavailable){
			// A failed recording affects only the optional page, not gesture motion or completion.
		}
	}

	private static Frame captureSoftware(View view){
		int width=view.getWidth(), height=view.getHeight();
		double scale=Math.min(1,Math.sqrt((double)MAX_PIXELS/((long)width*height)));
		Bitmap bitmap=Bitmap.createBitmap(Math.max(1,(int)(width*scale)),Math.max(1,(int)(height*scale)),Bitmap.Config.ARGB_8888);
		boolean captured=false;
		try{
			Canvas canvas=new Canvas(bitmap);
			canvas.scale((float)bitmap.getWidth()/width,(float)bitmap.getHeight()/height);
			view.draw(canvas);
			Paint paint=new Paint(Paint.FILTER_BITMAP_FLAG);
			Frame frame=(target,bounds)->target.drawBitmap(bitmap,null,bounds,paint);
			captured=true;
			return frame;
		}finally{ if(!captured) bitmap.recycle(); }
	}

	@RequiresApi(29)
	private static final class Api29{
		@DoNotInline static Frame capture(View view){
			RenderNode page=new RenderNode("Back preview");
			page.setPosition(0,0,view.getWidth(),view.getHeight());
			Canvas recording=page.beginRecording();
			try{ view.draw(recording); }
			finally{ page.endRecording(); }
			if(!page.hasDisplayList()) return null;
			return (canvas,bounds)->{
				if(!canvas.isHardwareAccelerated()) return;
				canvas.translate(bounds.left,bounds.top);
				canvas.drawRenderNode(page);
			};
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

	private BackStackPreview(FrameLayout parent,FrameLayout outgoing,FrameLayout previous,View previousView,
			boolean fromLeft,BooleanSupplier allowed,BooleanSupplier canPreviewContent,Runnable invalidated){
		this.parent=parent; this.outgoing=outgoing; this.previous=previous; this.previousView=previousView;
		this.allowed=allowed; this.canPreviewContent=canPreviewContent; this.invalidated=invalidated;
		contentAdmitted=canPreviewContent.getAsBoolean();
		surfaceColor=UiUtils.getThemeColor(parent.getContext(),R.attr.colorM3Surface) | 0xff000000;
		initialX=outgoing.getTranslationX();
		distance=outgoing.getWidth()*(fromLeft ? .32f : -.32f);
		observer=parent.getViewTreeObserver();
		observer.addOnPreDrawListener(preDraw);
		layer=new Drawable(){
			@Override public void draw(Canvas canvas){
				if(closed || progress<=0f || !isCurrent()) return;
				int save=canvas.save();
				try{
					// Only paint the newly uncovered strip. A plain surface never exposes hidden content.
					float originalLeft=outgoing.getLeft()+initialX, x=outgoing.getX();
					int width=outgoing.getWidth();
					boolean visible=distance>0f
							? canvas.clipRect(originalLeft,outgoing.getTop(),x,outgoing.getBottom())
							: canvas.clipRect(x+width,outgoing.getTop(),originalLeft+width,outgoing.getBottom());
					if(!visible) return;
					canvas.drawColor(surfaceColor);
					if(!captureAttempted) capture(canvas);
					if(!closed && frame!=null && isCurrent()) frame.draw(canvas,snapshotBounds);
				}finally{ canvas.restoreToCount(save); }
			}
			@Override public void setAlpha(int alpha){}
			@Override public void setColorFilter(android.graphics.ColorFilter colorFilter){}
			@Override public int getOpacity(){ return android.graphics.PixelFormat.TRANSLUCENT; }
		};
		layer.setBounds(0,0,parent.getWidth(),parent.getHeight());
		parent.getOverlay().add(layer);
	}

	private boolean isCurrent(){
		return allowed.getAsBoolean() && outgoing.getParent()==parent && outgoing.isShown() && previous.getParent()==parent
				&& (!contentAdmitted || canPreviewContent.getAsBoolean()
				&& (frame==null || previousView.isAttachedToWindow()));
	}

	void progress(float value){
		if(closed) return;
		if(!isCurrent()){ invalidated.run(); return; }
		progress=Float.isFinite(value) ? Math.max(0f,Math.min(1f,value)) : 0f;
		outgoing.setTranslationX(initialX+distance*progress);
		layer.invalidateSelf();
	}

	private boolean onPreDraw(){
		if(!isCurrent()) invalidated.run();
		return true;
	}

	Commit finish(){
		Commit handoff=closed || !isCurrent() ? null : new Commit(outgoing,previous,outgoing.getTranslationX(),initialX+Math.copySign(outgoing.getWidth(),distance),progress);
		close();
		return handoff;
	}

	void close(){
		if(closed) return;
		closed=true;
		if(observer.isAlive()) observer.removeOnPreDrawListener(preDraw);
		parent.getOverlay().remove(layer);
		outgoing.setTranslationX(initialX);
		// A queued hardware frame may still hold this drawing; don't recycle it out from under RenderThread.
		frame=null;
		parent.invalidate();
	}
}
