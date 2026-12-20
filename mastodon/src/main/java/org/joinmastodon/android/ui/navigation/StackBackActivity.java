package org.joinmastodon.android.ui.navigation;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.Fragment;
import android.app.FragmentManager;
import android.os.Build;
import android.os.Bundle;
import android.util.Log;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.window.BackEvent;
import android.window.OnBackAnimationCallback;
import android.window.OnBackInvokedCallback;
import android.window.OnBackInvokedDispatcher;

import androidx.annotation.DoNotInline;
import androidx.annotation.RequiresApi;

import org.joinmastodon.android.GlobalUserPreferences;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Objects;
import java.util.function.BooleanSupplier;

import me.grishka.appkit.FragmentStackActivity;
import me.grishka.appkit.fragments.CustomTransitionsFragment;

/** Back dispatch for the platform fragments hosted by AppKit; AppKit still owns the stack. */
public abstract class StackBackActivity extends FragmentStackActivity{
	private record LocalBack(Fragment fragment, Runnable action){}
	private record Target(Fragment top, FrameLayout outgoing, Fragment previous, FrameLayout underneath, Runnable action){}
	private final ArrayList<LocalBack> localBack=new ArrayList<>();
	private final Runnable refreshAfterLifecycle=this::refreshBackCallbacks;
	private final FragmentManager.FragmentLifecycleCallbacks backLifecycle=new FragmentManager.FragmentLifecycleCallbacks(){
		@Override public void onFragmentViewCreated(FragmentManager fm,Fragment fragment,View view,Bundle state){ postBackRefresh(); }
		@Override public void onFragmentResumed(FragmentManager fm,Fragment fragment){ postBackRefresh(); }
		@Override public void onFragmentViewDestroyed(FragmentManager fm,Fragment fragment){
			localBack.removeIf(entry->entry.fragment==fragment);
			postBackRefresh();
		}
		@Override public void onFragmentDetached(FragmentManager fm,Fragment fragment){
			localBack.removeIf(entry->entry.fragment==fragment);
			postBackRefresh();
		}
	};
	private boolean resumed;
	private SystemBack systemBack;
	private Target registeredTarget;
	private Gesture gesture;
	private BackStackPreview previewCommit;
	private Animator predictiveExit;

	/** An optional, visible same-window action with precedence over fragment callbacks. */
	protected Runnable preferredBackAction(Fragment top){ return null; }
	protected boolean handleLegacyBack(Fragment top){ return false; }
	protected BooleanSupplier previewPermission(Fragment outgoing,Fragment underneath){ return ()->false; }
	protected boolean canCommitBack(){ return true; }
	protected BooleanSupplier backOwner(){ return this::canCommitBack; }

	@Override protected void onCreate(Bundle state){
		super.onCreate(state);
		if(Build.VERSION.SDK_INT>=33){
			systemBack=Api33.create(this);
			systemBack.removeAppKitCallback();
			getFragmentManager().registerFragmentLifecycleCallbacks(backLifecycle,true);
		}
	}

	@Override protected void onPostResume(){
		super.onPostResume();
		resumed=true;
		refreshBackCallbacks();
	}

	@Override protected void onPause(){
		resumed=false;
		invalidateGesture();
		endPredictiveExit();
		refreshBackCallbacks();
		super.onPause();
	}

	@Override protected void onSaveInstanceState(Bundle state){
		invalidateGesture();
		endPredictiveExit();
		super.onSaveInstanceState(state);
		refreshBackCallbacks();
	}

	@Override protected void onDestroy(){
		resumed=false;
		invalidateGesture();
		endPredictiveExit();
		if(systemBack!=null){
			getWindow().getDecorView().removeCallbacks(refreshAfterLifecycle);
			getFragmentManager().unregisterFragmentLifecycleCallbacks(backLifecycle);
			systemBack.setTarget(false);
			localBack.clear();
		}
		super.onDestroy();
	}

	@Override public void onWindowFocusChanged(boolean hasFocus){
		super.onWindowFocusChanged(hasFocus);
		if(!hasFocus){ invalidateGesture(); endPredictiveExit(); }
	}

	@Override public void showFragment(Fragment fragment){
		invalidateGesture();
		super.showFragment(fragment);
		if(systemBack!=null){
			if(!systemBack.removeAppKitCallback()){
				// If an AppKit update changes its private bridge, still register our route last.
				registeredTarget=null;
				systemBack.setTarget(false);
			}
			refreshBackCallbacks();
		}
	}

	@Override public void removeFragment(Fragment fragment,boolean hideKeyboard){
		invalidateGesture();
		super.removeFragment(fragment,hideKeyboard);
		refreshBackCallbacks();
	}

	@Override public void showFragmentClearingBackStack(Fragment fragment){
		invalidateGesture();
		super.showFragmentClearingBackStack(fragment);
		refreshBackCallbacks();
	}

	@Override public void addBackCallback(Fragment fragment,Runnable action){
		if(Build.VERSION.SDK_INT<33){ super.addBackCallback(fragment,action); return; }
		localBack.removeIf(entry->entry.action==action);
		localBack.add(new LocalBack(fragment,action));
		refreshBackCallbacks();
	}

	@Override public void removeBackCallback(Runnable action){
		if(Build.VERSION.SDK_INT<33){ super.removeBackCallback(action); return; }
		localBack.removeIf(entry->entry.action==action);
		refreshBackCallbacks();
	}

	@Override public void onBackPressed(){
		if(Build.VERSION.SDK_INT<33){
			if(!handleLegacyBack(fragmentAt(fragmentContainers.size()-1))) super.onBackPressed();
			return;
		}
		// AOSP 13 uses the application-wide opt-in; a per-Activity opt-in can still take this path.
		Target target=target();
		if(!canCommitBack() || blockInputEvents || instanceStateSaved || getFragmentManager().isStateSaved()) return;
		if(target==null) super.onBackPressed();
		else commit(target,null);
	}

	private Fragment fragmentAt(int index){
		return index<0 ? null : getFragmentManager().findFragmentById(fragmentContainers.get(index).getId());
	}

	private Target target(){
		int index=fragmentContainers.size()-1;
		Fragment top=fragmentAt(index);
		if(top==null) return null;
		FrameLayout outgoing=fragmentContainers.get(index);
		Runnable preferred=preferredBackAction(top);
		if(preferred!=null) return new Target(top,outgoing,null,null,preferred);
		for(int i=localBack.size()-1;i>=0;i--){
			LocalBack entry=localBack.get(i);
			View view=entry.fragment.getView();
			if(view==null || !entry.fragment.isVisible() || !view.isShown()) continue;
			Fragment root=entry.fragment;
			while(root.getParentFragment()!=null) root=root.getParentFragment();
			if(root==top) return new Target(top,outgoing,null,null,entry.action);
		}
		Fragment previous=fragmentAt(index-1);
		return previous==null ? null : new Target(top,outgoing,previous,fragmentContainers.get(index-1),null);
	}

	private void postBackRefresh(){
		View decor=getWindow().getDecorView();
		decor.removeCallbacks(refreshAfterLifecycle);
		decor.post(refreshAfterLifecycle);
	}

	public final void refreshBackCallbacks(){
		if(systemBack==null) return;
		Target next=resumed && !isDestroyed() && !isFinishing() && !instanceStateSaved && !getFragmentManager().isStateSaved() ? target() : null;
		if(Objects.equals(next,registeredTarget)) return;
		invalidateGesture();
		registeredTarget=next;
		systemBack.setTarget(next!=null);
	}

	private boolean canDispatch(){
		return resumed && !isFinishing() && !isDestroyed() && !instanceStateSaved && !getFragmentManager().isStateSaved()
				&& !blockInputEvents && runningAnimators.isEmpty() && canCommitBack();
	}

	private void startGesture(boolean fromLeft,float startY){
		cancelGesture();
		Target chosen=registeredTarget;
		BooleanSupplier owner=backOwner();
		gesture=new Gesture(chosen,owner);
		if(chosen==null || !canDispatch() || !owner.getAsBoolean() || !chosen.equals(target())){
			gesture.valid=false;
			return;
		}
		if(chosen.action!=null || chosen.top instanceof CustomTransitionsFragment || chosen.previous instanceof CustomTransitionsFragment
				|| !canAnimateBack()) return;
		View previousView=chosen.previous.getView();
		BooleanSupplier permission=previewPermission(chosen.top,chosen.previous);
		Gesture active=gesture;
		active.preview=BackStackPreview.begin(content,chosen.outgoing,chosen.underneath,previousView,fromLeft,startY,
				()->active.valid && canDispatch() && owner.getAsBoolean() && permission.getAsBoolean() && chosen.equals(target()),
				this::invalidateGesture);
	}

	private boolean canAnimateBack(){
		return GlobalUserPreferences.isPredictiveBackAnimationEnabled() && !GlobalUserPreferences.reduceMotion
				&& ValueAnimator.areAnimatorsEnabled() && (getWindow().getAttributes().flags & WindowManager.LayoutParams.FLAG_SECURE)==0;
	}

	public final void onPredictiveBackPreferenceChanged(){
		if(!GlobalUserPreferences.isPredictiveBackAnimationEnabled()){
			clearGesturePreview();
			endPredictiveExit();
		}
	}

	private void progressGesture(float progress,float y){
		if(!canAnimateBack()) clearGesturePreview();
		else if(gesture!=null && gesture.preview!=null) gesture.preview.progress(progress,y);
	}

	private void clearGesturePreview(){
		if(gesture!=null && gesture.preview!=null){ gesture.preview.close(); gesture.preview=null; }
	}

	private void endPredictiveExit(){
		if(predictiveExit!=null) predictiveExit.end();
	}

	private void cancelGesture(){
		invalidateGesture();
		gesture=null;
	}

	private void invalidateGesture(){
		if(gesture==null) return;
		gesture.valid=false;
		clearGesturePreview();
	}

	private void invokeSystemBack(){
		if(!canAnimateBack()) clearGesturePreview();
		Gesture active=gesture;
		gesture=null;
		if(active==null){ commit(registeredTarget,null); return; } // Button or accessibility Back.
		BackStackPreview preview=active.preview;
		if(!active.valid || !active.owner.getAsBoolean() || preview!=null && !preview.isValid()){
			if(preview!=null) preview.close();
			return;
		}
		if(preview!=null && !preview.hasVisualProgress()){
			preview.close();
			preview=null;
		}
		commit(active.target,preview);
	}

	private void commit(Target chosen,BackStackPreview handoff){
		if(chosen==null || !canDispatch() || !chosen.equals(target())){
			if(handoff!=null) handoff.close();
			return;
		}
		if(chosen.action!=null) chosen.action.run();
		else{
			previewCommit=handoff;
			try{ removeFragment(chosen.top,true); }
			finally{
				if(previewCommit!=null) previewCommit.close();
				previewCommit=null;
			}
		}
		refreshBackCallbacks();
	}

	@Override protected Animator createFragmentExitTransition(View previous,View outgoing){
		Animator continuation=previewCommit==null ? null : previewCommit.handOff(previous,outgoing);
		if(continuation==null) return super.createFragmentExitTransition(previous,outgoing);
		previewCommit=null;
		predictiveExit=continuation;
		continuation.addListener(new AnimatorListenerAdapter(){
			@Override public void onAnimationEnd(Animator animator){ if(predictiveExit==animator) predictiveExit=null; }
		});
		return continuation;
	}

	private static final class Gesture{
		final Target target;
		final BooleanSupplier owner;
		BackStackPreview preview;
		boolean valid=true;
		Gesture(Target target,BooleanSupplier owner){ this.target=target; this.owner=owner; }
	}

	private interface SystemBack{
		boolean removeAppKitCallback();
		void setTarget(boolean enabled);
	}

	@RequiresApi(33)
	private static final class Api33 implements SystemBack{
		private final StackBackActivity host;
		private final OnBackInvokedDispatcher dispatcher;
		private final OnBackInvokedCallback appKitStackCallback;
		private OnBackInvokedCallback callback;
		private int generation;

		@DoNotInline static SystemBack create(StackBackActivity host){ return new Api33(host); }

		private Api33(StackBackActivity host){
			this.host=host;
			dispatcher=host.getOnBackInvokedDispatcher();
			appKitStackCallback=getAppKitStackCallback(host);
		}

		private static OnBackInvokedCallback getAppKitStackCallback(StackBackActivity host){
			// AppKit 1.4.8 registers an unconditional pop callback on each push. Suppress just
			// that dependency's callback, not the platform's system callback, IME or other windows.
			// There is no public AppKit hook; no Android hidden APIs are used here.
			try{
				Field field=FragmentStackActivity.class.getDeclaredField("stackOnBackInvokedCallback");
				field.setAccessible(true);
				if(field.get(host) instanceof OnBackInvokedCallback nativeCallback) return nativeCallback;
			}catch(ReflectiveOperationException | SecurityException failure){
				Log.w("StackBackActivity","AppKit back bridge changed; retaining its fallback callback",failure);
			}
			return null;
		}

		@Override public boolean removeAppKitCallback(){
			if(appKitStackCallback==null) return false;
			dispatcher.unregisterOnBackInvokedCallback(appKitStackCallback);
			return true;
		}

		@Override public void setTarget(boolean enabled){
			int ticket=++generation;
			if(callback!=null){ dispatcher.unregisterOnBackInvokedCallback(callback); callback=null; }
			if(!enabled) return;
			Runnable invoke=()->{ if(ticket==generation) host.invokeSystemBack(); };
			callback=Build.VERSION.SDK_INT>=34 ? Api34.create(this,ticket,invoke) : invoke::run;
			dispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT,callback);
		}
	}

	@RequiresApi(34)
	private static final class Api34{
		@DoNotInline static OnBackInvokedCallback create(Api33 back,int ticket,Runnable invoke){
			return new OnBackAnimationCallback(){
				@Override public void onBackStarted(BackEvent event){ if(ticket==back.generation) back.host.startGesture(event.getSwipeEdge()==BackEvent.EDGE_LEFT,event.getTouchY()); }
				@Override public void onBackProgressed(BackEvent event){ if(ticket==back.generation) back.host.progressGesture(event.getProgress(),event.getTouchY()); }
				@Override public void onBackCancelled(){ if(ticket==back.generation) back.host.cancelGesture(); }
				@Override public void onBackInvoked(){ invoke.run(); }
			};
		}
	}
}
