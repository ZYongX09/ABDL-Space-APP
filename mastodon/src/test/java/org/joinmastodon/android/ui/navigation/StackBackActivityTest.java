package org.joinmastodon.android.ui.navigation;

import android.animation.Animator;
import android.app.Fragment;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.util.Pair;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.window.BackEvent;
import android.window.OnBackAnimationCallback;
import android.window.OnBackInvokedCallback;
import android.window.OnBackInvokedDispatcher;

import org.joinmastodon.android.ActivityBackTestSupport;
import org.joinmastodon.android.CompatibilityTestApplication;
import org.joinmastodon.android.GlobalUserPreferences;
import org.joinmastodon.android.R;
import org.joinmastodon.android.ui.utils.UiUtils;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.annotation.LooperMode;
import org.robolectric.shadows.ShadowLooper;
import org.robolectric.util.ReflectionHelpers;

import java.util.List;
import java.util.function.BooleanSupplier;

import static org.junit.Assert.*;

@SuppressWarnings("deprecation")
@RunWith(RobolectricTestRunner.class)
@Config(sdk=35, application=CompatibilityTestApplication.class)
@LooperMode(LooperMode.Mode.PAUSED)
public class StackBackActivityTest{
	private ActivityController<Host> lifecycle;
	private Host host;
	private boolean oldReduceMotion;

	@Before public void createHost(){
		oldReduceMotion=GlobalUserPreferences.reduceMotion;
		GlobalUserPreferences.reduceMotion=false;
		me.grishka.appkit.utils.V.setApplicationContext(RuntimeEnvironment.getApplication());
		ActivityBackTestSupport.enablePlatformBack();
		lifecycle=Robolectric.buildActivity(Host.class);
		host=lifecycle.get();
		host.setTheme(R.style.Theme_Mastodon_Light);
		lifecycle.setup().visible();
	}

	@After public void closeHost(){
		if(lifecycle!=null) lifecycle.close();
		GlobalUserPreferences.reduceMotion=oldReduceMotion;
	}

	@Test @Config(sdk={34,35}) public void followsBothEdgesAndRestoresHiddenPageOnCancel(){
		Page root=push(), detail=push();
		assertTrue(root.isHidden());
		FrameLayout outgoing=host.topContainer();
		float initial=outgoing.getTranslationX();
		for(int edge:new int[]{BackEvent.EDGE_LEFT,BackEvent.EDGE_RIGHT}){
			OnBackAnimationCallback back=(OnBackAnimationCallback)onlyAppCallback();
			back.onBackStarted(event(0,edge));
			back.onBackProgressed(event(.55f,edge));
			assertTrue(edge==BackEvent.EDGE_LEFT ? outgoing.getTranslationX()>initial : outgoing.getTranslationX()<initial);
			assertSame(detail,host.top()); assertEquals(2,host.depth()); assertTrue(root.isHidden());
			back.onBackCancelled();
			assertEquals(initial,outgoing.getTranslationX(),.001f);
			assertSame(detail,host.top()); assertTrue(root.isHidden());
		}
	}

	@Test @GraphicsMode(GraphicsMode.Mode.NATIVE) public void drawsPreviousPageWithoutShowingIt(){
		Page root=push(); root.getView().setBackgroundColor(Color.GREEN);
		Page detail=push(); detail.getView().setBackgroundColor(Color.BLUE);
		OnBackAnimationCallback back=(OnBackAnimationCallback)onlyAppCallback();
		back.onBackStarted(event(0,BackEvent.EDGE_LEFT)); back.onBackProgressed(event(.55f,BackEvent.EDGE_LEFT));
		assertTrue(root.isHidden());
		assertEquals(Color.GREEN,host.colorAt(20,120));
		assertEquals(Color.BLUE,host.colorAt(250,120));
		back.onBackCancelled();
		assertEquals(Color.BLUE,host.colorAt(20,120));
		assertTrue(root.isHidden());
	}

	@Test @GraphicsMode(GraphicsMode.Mode.NATIVE) public void hardwareOnlyPageDoesNotBlockMotionWhenRecordingFails(){
		Page root=push(); Page detail=push(); detail.getView().setBackgroundColor(Color.BLUE);
		root.hardwareOnly=true;
		root.drawAttempts=0;
		FrameLayout outgoing=host.topContainer();
		float initial=outgoing.getTranslationX();
		OnBackAnimationCallback back=(OnBackAnimationCallback)onlyAppCallback();
		back.onBackStarted(event(0,BackEvent.EDGE_LEFT));
		assertEquals(0,root.drawAttempts);
		back.onBackProgressed(event(.55f,BackEvent.EDGE_LEFT));
		assertTrue(outgoing.getTranslationX()>initial);
		assertEquals(host.surfaceColor(),host.colorAt(20,120));
		assertEquals(1,root.drawAttempts);
		assertEquals(Color.BLUE,host.colorAt(250,120));
		assertEquals(1,root.drawAttempts);
		assertTrue(root.isHidden()); assertSame(detail,host.top());
		back.onBackCancelled();
		assertEquals(initial,outgoing.getTranslationX(),.001f);
		assertEquals(Color.BLUE,host.colorAt(20,120));
		back.onBackStarted(event(0,BackEvent.EDGE_LEFT));
		back.onBackProgressed(event(.7f,BackEvent.EDGE_LEFT));
		back.onBackInvoked();
		assertEquals(1,host.removals); assertSame(root,host.top());
	}

	@Test @GraphicsMode(GraphicsMode.Mode.NATIVE) public void unavailablePermissionNeverDrawsTheHiddenContent(){
		Page root=push(); root.getView().setBackgroundColor(Color.GREEN);
		Page detail=push(); detail.getView().setBackgroundColor(Color.BLUE);
		root.drawAttempts=0;
		host.previewAllowed=false;
		OnBackAnimationCallback back=(OnBackAnimationCallback)onlyAppCallback();
		back.onBackStarted(event(0,BackEvent.EDGE_RIGHT));
		// An allow arriving mid-gesture cannot enable capture for an already running gesture.
		host.previewAllowed=true;
		back.onBackProgressed(event(.6f,BackEvent.EDGE_RIGHT));
		assertTrue(host.topContainer().getTranslationX()<0);
		assertEquals(host.surfaceColor(),host.colorAt(340,120));
		assertEquals(0,root.drawAttempts);
		assertTrue(root.isHidden()); assertSame(detail,host.top());
		back.onBackCancelled();
		assertEquals(Color.BLUE,host.colorAt(340,120));
	}

	@Test @GraphicsMode(GraphicsMode.Mode.NATIVE) public void revocationOrFocusLossClearsThePreviewWithoutPopping(){
		Page root=push(); root.getView().setBackgroundColor(Color.GREEN);
		Page detail=push(); detail.getView().setBackgroundColor(Color.BLUE);
		OnBackAnimationCallback back=(OnBackAnimationCallback)onlyAppCallback();
		back.onBackStarted(event(0,BackEvent.EDGE_LEFT)); back.onBackProgressed(event(.55f,BackEvent.EDGE_LEFT));
		assertEquals(Color.GREEN,host.colorAt(20,120));
		host.previewAllowed=false;
		host.dispatchPreDraw();
		assertEquals(Color.BLUE,host.colorAt(20,120));
		back.onBackInvoked(); assertSame(detail,host.top()); assertTrue(root.isHidden());
		host.previewAllowed=true;
		back.onBackStarted(event(0,BackEvent.EDGE_LEFT)); back.onBackProgressed(event(.55f,BackEvent.EDGE_LEFT));
		assertEquals(Color.GREEN,host.colorAt(20,120));
		host.onWindowFocusChanged(false);
		assertEquals(Color.BLUE,host.colorAt(20,120));
		back.onBackInvoked(); assertSame(detail,host.top()); assertTrue(root.isHidden());
	}

	@Test public void secureAndReducedMotionWindowsKeepBackWithoutPreview(){
		Page root=push(), detail=push();
		OnBackAnimationCallback back=(OnBackAnimationCallback)onlyAppCallback();
		host.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
		back.onBackStarted(event(0,BackEvent.EDGE_LEFT)); back.onBackProgressed(event(.7f,BackEvent.EDGE_LEFT));
		assertEquals(0f,host.topContainer().getTranslationX(),.001f);
		back.onBackCancelled(); assertSame(detail,host.top());
		host.getWindow().clearFlags(WindowManager.LayoutParams.FLAG_SECURE);
		GlobalUserPreferences.reduceMotion=true;
		back.onBackStarted(event(0,BackEvent.EDGE_LEFT)); back.onBackProgressed(event(.7f,BackEvent.EDGE_LEFT));
		assertEquals(0f,host.topContainer().getTranslationX(),.001f);
		back.onBackInvoked(); assertEquals(1,host.removals); assertSame(root,host.top());
	}

	@Test public void commitPopsOnceAndLeavesSystemCallbackAtRoot(){
		Page root=push(); push();
		OnBackAnimationCallback back=(OnBackAnimationCallback)onlyAppCallback();
		back.onBackStarted(event(0,BackEvent.EDGE_LEFT)); back.onBackProgressed(event(.52f,BackEvent.EDGE_LEFT));
		float position=host.topContainer().getTranslationX();
		back.onBackInvoked();
		assertEquals(1,host.removals); assertSame(root,host.top());
		assertEquals(position,host.exitStart,.01f);
		back.onBackInvoked(); // A stale dispatcher event cannot remove the new top.
		assertEquals(1,host.removals);
		assertNull(appCallback());
	}

	@Test public void localOverlayWinsAndHiddenPageCallbackNeverConsumesBack(){
		Page root=push(); int[] calls={0}; Runnable hidden=()->calls[0]+=10;
		host.addBackCallback(root,hidden);
		assertNotNull(appCallback());
		Page detail=push(); Runnable close=()->{ calls[0]++; host.removeBackCallback(host.localAction); };
		host.localAction=close;
		host.addBackCallback(detail,close);
		OnBackAnimationCallback back=(OnBackAnimationCallback)onlyAppCallback();
		back.onBackStarted(event(0,BackEvent.EDGE_LEFT)); back.onBackProgressed(event(.7f,BackEvent.EDGE_LEFT));
		assertEquals(0,calls[0]); assertEquals(0f,host.topContainer().getTranslationX(),.001f);
		back.onBackCancelled(); assertEquals(0,calls[0]);
		back.onBackInvoked(); assertEquals(1,calls[0]); assertSame(detail,host.top());
		onlyAppCallback().onBackInvoked(); assertSame(root,host.top()); assertEquals(1,calls[0]);
		host.removeBackCallback(hidden); assertNull(appCallback());
	}

	@Test public void losingPermissionOrIdentityRetiresInFlightGesture(){
		Page root=push(), detail=push(); FrameLayout outgoing=host.topContainer();
		OnBackAnimationCallback back=(OnBackAnimationCallback)onlyAppCallback();
		back.onBackStarted(event(0,BackEvent.EDGE_LEFT)); back.onBackProgressed(event(.5f,BackEvent.EDGE_LEFT));
		assertTrue(outgoing.getTranslationX()>0);
		host.previewAllowed=false;
		back.onBackProgressed(event(.7f,BackEvent.EDGE_LEFT));
		assertEquals(0f,outgoing.getTranslationX(),.001f);
		back.onBackInvoked(); assertSame(detail,host.top()); assertTrue(root.isHidden());
		host.previewAllowed=true;
		back.onBackStarted(event(0,BackEvent.EDGE_LEFT)); back.onBackProgressed(event(.5f,BackEvent.EDGE_LEFT));
		host.ownerEpoch++;
		back.onBackInvoked(); assertSame(detail,host.top()); assertEquals(0f,outgoing.getTranslationX(),.001f);
	}

	@Test public void replacingPageInvalidatesTheOldCallback(){
		push(); push(); OnBackAnimationCallback old=(OnBackAnimationCallback)onlyAppCallback();
		old.onBackStarted(event(0,BackEvent.EDGE_LEFT)); old.onBackProgressed(event(.5f,BackEvent.EDGE_LEFT));
		Page replacement=push();
		old.onBackInvoked();
		assertSame(replacement,host.top()); assertEquals(3,host.depth());
	}

	@Test @Config(sdk={26,27,33}) public void oldBackStillRunsLocalActionBeforePop(){
		Page root=push(), detail=push(); int[] invoked={0}; Runnable local=()->invoked[0]++;
		host.addBackCallback(detail,local);
		if(Build.VERSION.SDK_INT==33){
			assertNotNull(onlyAppCallback());
			onlyAppCallback().onBackInvoked();
		}else host.onBackPressed();
		assertEquals(1,invoked[0]); assertSame(detail,host.top());
		host.removeBackCallback(local);
		host.onBackPressed();
		assertSame(root,host.top()); assertEquals(1,host.removals);
	}

	private Page push(){
		Page page=new Page(); host.showFragment(page);
		View decor=host.getWindow().getDecorView();
		for(int i=0;i<2;i++){
			decor.measure(View.MeasureSpec.makeMeasureSpec(360,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(720,View.MeasureSpec.EXACTLY));
			decor.layout(0,0,360,720); decor.getViewTreeObserver().dispatchOnPreDraw(); ShadowLooper.idleMainLooper();
		}
		assertSame(page,host.top());
		return page;
	}

	private static BackEvent event(float progress,int edge){ return new BackEvent(0,300,progress,edge); }
	private OnBackInvokedCallback onlyAppCallback(){
		OnBackInvokedCallback callback=appCallback();
		assertNotNull("In-app back owns the window",callback);
		return callback;
	}

	private OnBackInvokedCallback appCallback(){
		// Inspect just the real registered application callbacks; system defaults use a lower priority.
		List<Pair<OnBackInvokedCallback,Integer>> all=ReflectionHelpers.getField(host.getOnBackInvokedDispatcher(),"mCallbacks");
		OnBackInvokedCallback appCallback=null;
		for(var entry:all){
			if(entry.second!=OnBackInvokedDispatcher.PRIORITY_DEFAULT) continue;
			assertNull("AppKit and our bridge must not both be registered",appCallback);
			appCallback=entry.first;
		}
		return appCallback;
	}

	public static class Host extends StackBackActivity{
		int removals, ownerEpoch;
		boolean previewAllowed=true;
		float exitStart;
		Runnable localAction;
		Fragment top(){ return depth()==0 ? null : getFragmentManager().findFragmentById(topContainer().getId()); }
		int depth(){ return fragmentContainers.size(); }
		FrameLayout topContainer(){ return fragmentContainers.get(depth()-1); }
		int surfaceColor(){ return UiUtils.getThemeColor(this,R.attr.colorM3Surface) | 0xff000000; }
		void dispatchPreDraw(){ content.getViewTreeObserver().dispatchOnPreDraw(); }
		int colorAt(int x,int y){
			Bitmap image=Bitmap.createBitmap(content.getWidth(),content.getHeight(),Bitmap.Config.ARGB_8888);
			try{ content.draw(new Canvas(image)); return image.getPixel(x,y); }
			finally{ image.recycle(); }
		}
		@Override protected BooleanSupplier previewPermission(Fragment from,Fragment to){ return ()->previewAllowed; }
		@Override protected BooleanSupplier backOwner(){ int epoch=ownerEpoch; return ()->epoch==ownerEpoch; }
		@Override protected Animator createFragmentEnterTransition(View previous,View next){ return null; }
		@Override protected Animator createFragmentExitTransition(View previous,View outgoing){
			super.createFragmentExitTransition(previous,outgoing);
			exitStart=outgoing.getTranslationX();
			return null;
		}
		@Override public void removeFragment(Fragment fragment,boolean hideKeyboard){ removals++; super.removeFragment(fragment,false); }
	}

	public static class Page extends Fragment{
		boolean hardwareOnly;
		int drawAttempts;
		@Override public View onCreateView(LayoutInflater inflater,ViewGroup container,Bundle state){
			return new FrameLayout(inflater.getContext()){
				@Override public void draw(Canvas canvas){
					drawAttempts++;
					if(hardwareOnly && !canvas.isHardwareAccelerated()) throw new IllegalArgumentException("Hardware-only drawing");
					super.draw(canvas);
				}
			};
		}
	}
}
