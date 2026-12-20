package org.joinmastodon.android.ui.navigation;

import android.animation.Animator;
import android.app.Fragment;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.window.BackEvent;
import android.window.OnBackAnimationCallback;
import android.window.OnBackInvokedCallback;

import org.joinmastodon.android.ActivityBackTestSupport;
import org.joinmastodon.android.CompatibilityTestApplication;
import org.joinmastodon.android.GlobalUserPreferences;
import org.joinmastodon.android.R;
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
	private Boolean savedAnimationChoice;

	@Before public void createHost(){
		org.joinmastodon.android.MastodonApp.context=RuntimeEnvironment.getApplication();
		var prefs=GlobalUserPreferences.getPrefs();
		savedAnimationChoice=prefs.contains("usePredictiveBackAnimation") ? prefs.getBoolean("usePredictiveBackAnimation",true) : null;
		GlobalUserPreferences.setPredictiveBackAnimationEnabled(true);
		oldReduceMotion=GlobalUserPreferences.reduceMotion;
		GlobalUserPreferences.reduceMotion=false;
		me.grishka.appkit.utils.V.setApplicationContext(RuntimeEnvironment.getApplication());
		ActivityBackTestSupport.enablePlatformBack();
		lifecycle=Robolectric.buildActivity(Host.class);
		host=lifecycle.get();
		host.setTheme(R.style.Theme_Mastodon_Light);
		lifecycle.setup().visible();
		ActivityBackTestSupport.useSoftwareWindow(host.contentView());
	}

	@After public void closeHost(){
		if(lifecycle!=null) lifecycle.close();
		GlobalUserPreferences.reduceMotion=oldReduceMotion;
		GlobalUserPreferences.setPredictiveBackAnimationEnabled(savedAnimationChoice==null || savedAnimationChoice);
		if(savedAnimationChoice==null) GlobalUserPreferences.getPrefs().edit().remove("usePredictiveBackAnimation").apply();
	}

	@Test @Config(sdk={34,35}) public void followsBothEdgesAndRestoresHiddenPageOnCancel(){
		Page root=push(), detail=push();
		assertTrue(root.isHidden());
		FrameLayout outgoing=host.topContainer();
		outgoing.setTranslationX(3f);
		outgoing.setTranslationY(4f);
		outgoing.setScaleX(.98f);
		outgoing.setScaleY(.97f);
		outgoing.setPivotX(25f);
		outgoing.setPivotY(40f);
		var outline=outgoing.getOutlineProvider();
		for(int edge:new int[]{BackEvent.EDGE_LEFT,BackEvent.EDGE_RIGHT}){
			OnBackAnimationCallback back=(OnBackAnimationCallback)onlyAppCallback();
			back.onBackStarted(event(0,edge));
			back.onBackProgressed(new BackEvent(0,420,.55f,edge));
			assertTrue(edge==BackEvent.EDGE_LEFT ? outgoing.getTranslationX()>3f : outgoing.getTranslationX()<3f);
			assertTrue(outgoing.getTranslationY()>4f);
			assertEquals(.98f*.945f,outgoing.getScaleX(),.001f);
			assertEquals(.97f*.945f,outgoing.getScaleY(),.001f);
			assertTrue(outgoing.getClipToOutline());
			assertEquals(1f,host.containerFor(root).getScaleX(),.001f);
			assertSame(detail,host.top()); assertEquals(2,host.depth()); assertTrue(root.isHidden());
			back.onBackCancelled();
			assertEquals(3f,outgoing.getTranslationX(),.001f);
			assertEquals(4f,outgoing.getTranslationY(),.001f);
			assertEquals(.98f,outgoing.getScaleX(),.001f);
			assertEquals(.97f,outgoing.getScaleY(),.001f);
			assertEquals(25f,outgoing.getPivotX(),.001f);
			assertEquals(40f,outgoing.getPivotY(),.001f);
			assertSame(outline,outgoing.getOutlineProvider());
			assertSame(detail,host.top()); assertTrue(root.isHidden());
		}
	}

	@Test @GraphicsMode(GraphicsMode.Mode.NATIVE) public void drawsPreviousPageWithoutShowingIt(){
		Page root=push(); root.getView().setBackgroundColor(Color.GREEN);
		Page detail=push(); detail.getView().setBackgroundColor(Color.BLUE);
		OnBackAnimationCallback back=(OnBackAnimationCallback)onlyAppCallback();
		back.onBackStarted(event(0,BackEvent.EDGE_LEFT)); back.onBackProgressed(event(.55f,BackEvent.EDGE_LEFT));
		assertTrue(root.isHidden());
		assertEquals(dimmed(Color.GREEN),host.colorAt(2,120));
		assertEquals(Color.BLUE,host.colorAt(250,120));
		back.onBackCancelled();
		assertEquals(Color.BLUE,host.colorAt(20,120));
		assertTrue(root.isHidden());
	}

	@Test @GraphicsMode(GraphicsMode.Mode.NATIVE) public void unavailableDrawingFallsBackToNormalBackWithoutAColoredPlaceholder(){
		Page root=push(); Page detail=push(); detail.getView().setBackgroundColor(Color.BLUE);
		root.hardwareOnly=true;
		root.drawAttempts=0;
		FrameLayout outgoing=host.topContainer();
		float initial=outgoing.getTranslationX();
		OnBackAnimationCallback back=(OnBackAnimationCallback)onlyAppCallback();
		back.onBackStarted(event(0,BackEvent.EDGE_LEFT));
		back.onBackProgressed(event(.55f,BackEvent.EDGE_LEFT));
		assertEquals(initial,outgoing.getTranslationX(),.001f);
		assertEquals(1f,outgoing.getScaleX(),.001f);
		assertEquals(Color.BLUE,host.colorAt(20,120));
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
		assertEquals(0f,host.topContainer().getTranslationX(),.001f);
		assertEquals(Color.BLUE,host.colorAt(340,120));
		assertEquals(0,root.drawAttempts);
		assertTrue(root.isHidden()); assertSame(detail,host.top());
		back.onBackInvoked();
		assertSame(root,host.top());
	}

	@Test @GraphicsMode(GraphicsMode.Mode.NATIVE) public void revocationOrFocusLossClearsThePreviewWithoutPopping(){
		Page root=push(); root.getView().setBackgroundColor(Color.GREEN);
		Page detail=push(); detail.getView().setBackgroundColor(Color.BLUE);
		OnBackAnimationCallback back=(OnBackAnimationCallback)onlyAppCallback();
		back.onBackStarted(event(0,BackEvent.EDGE_LEFT)); back.onBackProgressed(event(.55f,BackEvent.EDGE_LEFT));
		assertEquals(dimmed(Color.GREEN),host.colorAt(2,120));
		host.previewAllowed=false;
		host.dispatchPreDraw();
		assertEquals(Color.BLUE,host.colorAt(20,120));
		back.onBackInvoked(); assertSame(detail,host.top()); assertTrue(root.isHidden());
		host.previewAllowed=true;
		back.onBackStarted(event(0,BackEvent.EDGE_LEFT)); back.onBackProgressed(event(.55f,BackEvent.EDGE_LEFT));
		assertEquals(dimmed(Color.GREEN),host.colorAt(2,120));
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

	@Test @GraphicsMode(GraphicsMode.Mode.NATIVE) public void commitPopsOnceAndHandsOffToTheRealParentAtTheSamePose(){
		Page root=push(); root.getView().setBackgroundColor(Color.GREEN);
		Page detail=push(); detail.getView().setBackgroundColor(Color.BLUE);
		FrameLayout outgoing=host.topContainer();
		assertFalse(outgoing.isPivotSet());
		OnBackAnimationCallback back=(OnBackAnimationCallback)onlyAppCallback();
		back.onBackStarted(event(0,BackEvent.EDGE_LEFT)); back.onBackProgressed(event(.52f,BackEvent.EDGE_LEFT));
		float position=outgoing.getTranslationX(), scale=outgoing.getScaleX();
		assertTrue(scale<1f);
		assertEquals(4,host.childCount());
		assertEquals(dimmed(Color.GREEN),host.colorAt(2,120));
		assertEquals(0,host.removals);
		back.onBackInvoked();
		assertEquals(1,host.removals); assertSame(root,host.top());
		assertFalse(root.isHidden());
		assertNotNull("AppKit must run the predictive exit animator",host.exit);
		assertEquals(position,outgoing.getTranslationX(),.01f);
		assertEquals(scale,outgoing.getScaleX(),.001f);
		assertEquals(3,host.childCount()); // The real parent, scrim and exiting page, no retained image.
		assertEquals(dimmed(Color.GREEN),host.colorAt(2,120));
		assertEquals(Color.BLUE,host.colorAt(250,120));
		back.onBackInvoked(); // A stale dispatcher event cannot remove the new top.
		assertEquals(1,host.removals);
		assertNull(appCallback());
		host.exit.end();
		assertEquals(1,host.childCount());
		assertEquals(Color.GREEN,host.colorAt(2,120));
		assertEquals(1f,outgoing.getScaleX(),.001f);
		assertFalse(outgoing.isPivotSet());
	}

	@Test public void disablingTheSettingDuringAGestureClearsPreviewButStillPops(){
		Page root=push(), detail=push();
		FrameLayout outgoing=host.topContainer();
		OnBackAnimationCallback back=(OnBackAnimationCallback)onlyAppCallback();
		back.onBackStarted(event(0,BackEvent.EDGE_LEFT)); back.onBackProgressed(event(.7f,BackEvent.EDGE_LEFT));
		assertTrue(outgoing.getScaleX()<1f);
		GlobalUserPreferences.setPredictiveBackAnimationEnabled(false);
		host.onPredictiveBackPreferenceChanged();
		assertEquals(1f,outgoing.getScaleX(),.001f);
		assertEquals(2,host.childCount());
		assertSame(back,onlyAppCallback());
		back.onBackProgressed(event(.8f,BackEvent.EDGE_LEFT));
		assertSame(detail,host.top());
		back.onBackInvoked();
		assertSame(root,host.top()); assertEquals(1,host.removals);
		assertNull(host.exit); assertNull(appCallback());
	}

	@Test public void surfaceContentDoesNotMoveOrPreventNormalBack(){
		Page root=push(), detail=push();
		((FrameLayout)root.getView()).addView(new android.view.SurfaceView(host));
		OnBackAnimationCallback back=(OnBackAnimationCallback)onlyAppCallback();
		back.onBackStarted(event(0,BackEvent.EDGE_LEFT)); back.onBackProgressed(event(.7f,BackEvent.EDGE_LEFT));
		assertEquals(1f,host.topContainer().getScaleX(),.001f);
		assertEquals(2,host.childCount());
		assertSame(detail,host.top());
		back.onBackInvoked();
		assertSame(root,host.top()); assertEquals(1,host.removals);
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
	private static int dimmed(int color){
		return Color.rgb(Color.red(color)*191/255,Color.green(color)*191/255,Color.blue(color)*191/255);
	}

	private OnBackInvokedCallback onlyAppCallback(){
		OnBackInvokedCallback callback=appCallback();
		assertNotNull("In-app back owns the window",callback);
		return callback;
	}

	private OnBackInvokedCallback appCallback(){ return ActivityBackTestSupport.registeredAppCallback(host); }

	public static class Host extends StackBackActivity{
		int removals, ownerEpoch;
		boolean previewAllowed=true;
		Animator exit;
		Runnable localAction;
		Fragment top(){ return depth()==0 ? null : getFragmentManager().findFragmentById(topContainer().getId()); }
		int depth(){ return fragmentContainers.size(); }
		int childCount(){ return content.getChildCount(); }
		View contentView(){ return content; }
		FrameLayout topContainer(){ return fragmentContainers.get(depth()-1); }
		FrameLayout containerFor(Fragment fragment){ return (FrameLayout)fragment.getView().getParent(); }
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
			// Ignore AppKit's normal exit fade in this fixture, but exercise the actual handoff animator.
			exit=outgoing.getScaleX()<1f ? super.createFragmentExitTransition(previous,outgoing) : null;
			return exit;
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
