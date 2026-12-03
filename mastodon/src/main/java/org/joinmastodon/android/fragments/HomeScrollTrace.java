package org.joinmastodon.android.fragments;

import android.os.Build;
import android.os.Trace;
import android.view.Choreographer;
import android.view.Display;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

/** Runs only during a local app trace, while the home list is actually scrolling. */
final class HomeScrollTrace extends RecyclerView.OnScrollListener implements View.OnAttachStateChangeListener, Choreographer.FrameCallback{
	private static final String NAME="ABDL.home.scroll";
	private static final long IDLE_GRACE_MS=500, TOLERANCE_NS=1_000_000;
	private final RecyclerView list;
	private final Runnable idle=this::stop;
	private boolean active, running, scrolling;
	private long previousFrame, framePeriod, started;
	private long frames, severe;

	HomeScrollTrace(RecyclerView list){
		this.list=list;
		list.addOnScrollListener(this);
		list.addOnAttachStateChangeListener(this);
	}

	void setActive(boolean active){
		this.active=active;
		if(!active) stop();
	}

	@Override public void onScrollStateChanged(@NonNull RecyclerView list,int state){
		scrolling=state!=RecyclerView.SCROLL_STATE_IDLE;
		list.removeCallbacks(idle);
		if(!scrolling){
			previousFrame=0;
			if(running){
				Choreographer.getInstance().removeFrameCallback(this);
				list.postDelayed(idle,IDLE_GRACE_MS);
			}
			return;
		}
		if(!eligible()){ stop(); return; }
		if(!running){
			Display display=list.getDisplay();
			framePeriod=1_000_000_000L / Math.max(1,Math.round(display==null ? 60f : display.getRefreshRate()));
			running=true;
			started=android.os.SystemClock.uptimeMillis();
			if(Build.VERSION.SDK_INT>=29) Api29.start();
		}
		Choreographer.getInstance().removeFrameCallback(this);
		Choreographer.getInstance().postFrameCallback(this);
	}

	private boolean eligible(){
		return active && list.isAttachedToWindow() && list.isShown() && list.hasWindowFocus()
				&& Build.VERSION.SDK_INT>=29 && Api29.enabled();
	}

	@Override public void doFrame(long nanos){
		if(!running) return;
		if(!eligible()){ stop(); return; }
		if(scrolling){
			if(previousFrame!=0){
				frames++;
				if(isSevere(nanos-previousFrame,framePeriod)) severe++;
			}
			previousFrame=nanos;
		}else previousFrame=0;
		Choreographer.getInstance().postFrameCallback(this);
	}

	static boolean isSevere(long interval,long period){ return interval-TOLERANCE_NS>4*period; }

	void stop(){
		list.removeCallbacks(idle);
		if(!running) return;
		running=false;
		Choreographer.getInstance().removeFrameCallback(this);
		if(Build.VERSION.SDK_INT>=29) Api29.finish(frames,severe,android.os.SystemClock.uptimeMillis()-started);
		previousFrame=frames=severe=0;
	}

	void dispose(){ stop(); list.removeOnScrollListener(this); list.removeOnAttachStateChangeListener(this); }

	@Override public void onViewAttachedToWindow(@NonNull View view){}
	@Override public void onViewDetachedFromWindow(@NonNull View view){ stop(); }

	@androidx.annotation.RequiresApi(29)
	private static final class Api29{
		@androidx.annotation.DoNotInline static boolean enabled(){ return Trace.isEnabled(); }
		@androidx.annotation.DoNotInline static void start(){ Trace.beginAsyncSection(NAME,0); }
		@androidx.annotation.DoNotInline static void finish(long frames,long severe,long duration){
			Trace.setCounter("ABDL.home.scroll.frame_intervals",frames);
			Trace.setCounter("ABDL.home.scroll.severe_gaps",severe);
			Trace.setCounter("ABDL.home.scroll.duration_ms",duration);
			Trace.endAsyncSection(NAME,0);
		}
	}
}
