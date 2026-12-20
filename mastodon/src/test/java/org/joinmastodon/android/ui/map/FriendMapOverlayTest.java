package org.joinmastodon.android.ui.map;

import android.app.Activity;
import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Rect;
import android.graphics.drawable.ColorDrawable;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;

import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import android.widget.ScrollView;
import android.widget.TextView;

import org.joinmastodon.android.CompatibilityTestApplication;
import org.joinmastodon.android.GlobalUserPreferences;
import org.joinmastodon.android.R;
import org.joinmastodon.android.model.map.MapModels;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowLooper;
import org.robolectric.util.ReflectionHelpers;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import me.grishka.appkit.utils.V;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk={26,31,35}, qualifiers="mdpi", application=CompatibilityTestApplication.class)
public class FriendMapOverlayTest{
	private Context context;
	private RecordingActions actions;
	@Before public void setup(){
		context=RuntimeEnvironment.getApplication(); context.setTheme(R.style.Theme_Mastodon_Dark);
		V.setApplicationContext(context); actions=new RecordingActions();
	}
	private MapModels.Settings settings(boolean accepted){
		MapModels.Settings settings=new MapModels.Settings(); settings.visibility="hidden"; settings.precisionLevel="city";
		settings.babyVerified=true; settings.visibilityConfirmed=true;
		settings.consent=new MapModels.Consent(); settings.consent.accepted=accepted;
		settings.consent.version=MapModels.CONSENT_VERSION; settings.consent.acceptedVersion=accepted?MapModels.CONSENT_VERSION:null;
		return settings;
	}
	private FriendMapOverlay overlay(boolean accepted){ return overlay(accepted,360,800); }
	private FriendMapOverlay overlay(boolean accepted,int width,int height){
		FriendMapOverlay overlay=new FriendMapOverlay(context,actions); overlay.updateSettings(settings(accepted));
		if(accepted) overlay.hideAccessGate(); else overlay.showConsent();
		layout(overlay,width,height); return overlay;
	}
	private void layout(FriendMapOverlay overlay,int widthDp,int heightDp){
		int width=V.dp(widthDp),height=V.dp(heightDp);
		for(int i=0;i<3;i++){
			overlay.measure(View.MeasureSpec.makeMeasureSpec(width,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(height,View.MeasureSpec.EXACTLY));
			overlay.layout(0,0,width,height);
		}
	}
	private <T> T field(FriendMapOverlay overlay,String name){ return ReflectionHelpers.getField(overlay,name); }
	private Button agree(FriendMapOverlay overlay){ return field(overlay,"consentButton"); }
	private void toBottom(FriendMapOverlay overlay){
		ScrollView scroll=field(overlay,"scroll"); scroll.scrollTo(0,scroll.getChildAt(0).getHeight());
	}
	private String consentDiagnostics(FriendMapOverlay overlay){
		ScrollView scroll=field(overlay,"scroll"); View body=field(overlay,"body");
		return "body="+body.getWidth()+"x"+body.getHeight()+" bottom="+body.getBottom()+" measured="+body.getMeasuredHeight()
				+" scroll="+scroll.getWidth()+"x"+scroll.getHeight()+" y="+scroll.getScrollY()
				+" canUp="+scroll.canScrollVertically(-1)+" canDown="+scroll.canScrollVertically(1)
				+" read="+field(overlay,"consentRead")+" layoutReady="+field(overlay,"consentLayoutReady")
				+" busy="+field(overlay,"busy")+" access="+field(overlay,"access")+" page="+overlay.state().page()
				+" panel="+overlay.findViewById(R.id.friend_map_panel).getHeight()+" lp="+overlay.findViewById(R.id.friend_map_panel).getLayoutParams().height
				+" target="+field(overlay,"panelHeight")+" column="+((View)field(overlay,"panelColumn")).getHeight()+" overlay="+overlay.getHeight();
	}

	@Test public void consentNeedsActualBottomAndEveryNavigationPathStaysLocked(){
		FriendMapOverlay overlay=overlay(false,360,600);
		ScrollView document=field(overlay,"scroll");
		assertTrue(consentDiagnostics(overlay),document.getHeight()>0);
		assertTrue("The reading test needs overflowing content",document.canScrollVertically(1));
		assertFalse(overlay.canSubmitConsent()); assertFalse(agree(overlay).isEnabled());
		agree(overlay).performClick(); assertEquals(0,actions.consents);
		assertTrue(overlay.onBackPressed()); overlay.showSettings(); overlay.showPerson(new MapModels.Point());
		overlay.enterMapDefaults(); overlay.showPin(); overlay.state().back(); overlay.state().setHeight(MapSheetState.Height.COLLAPSED);
		assertEquals(MapSheetState.Page.CONSENT,overlay.state().page()); assertEquals(MapSheetState.Height.EXPANDED,overlay.state().height());
		toBottom(overlay); assertTrue(consentDiagnostics(overlay),overlay.canSubmitConsent()); assertTrue(agree(overlay).isEnabled());
		agree(overlay).performClick(); assertEquals(1,actions.consents);
		overlay.setBusy(true); assertFalse(overlay.canSubmitConsent()); agree(overlay).performClick(); assertEquals(1,actions.consents);
		overlay.setBusy(false); layout(overlay,360,800); assertTrue(overlay.canSubmitConsent());
		overlay.dispose();
	}
	@Test public void oldAcceptedVersionDoesNotUnlockConsent(){
		FriendMapOverlay overlay=overlay(true); MapModels.Settings old=settings(true); old.consent.acceptedVersion="v1";
		overlay.updateSettings(old); overlay.showConsent(); overlay.hideAccessGate();
		assertEquals(MapSheetState.Page.CONSENT,overlay.state().page()); assertTrue(overlay.state().consentRequired());
		assertFalse(overlay.canSubmitConsent()); overlay.dispose();
	}
	@Test public void allGateTransitionsReplaceLoadingAndErrorOffersOnlyRetry(){
		FriendMapOverlay overlay=overlay(true); overlay.showLoadingGate();
		overlay.showErrorGate("Retry me"); List<Button> buttons=new ArrayList<>(); collectButtons(field(overlay,"gateColumn"),buttons);
		assertEquals(1,buttons.size()); assertEquals(context.getString(R.string.map_ui_retry),buttons.get(0).getText().toString());
		buttons.get(0).performClick(); assertEquals(1,actions.refreshes);
		overlay.showVerificationGate(); assertEquals(View.VISIBLE,((View)field(overlay,"verificationGate")).getVisibility());
		assertEquals(View.GONE,overlay.findViewById(R.id.friend_map_panel).getVisibility());
		assertEquals(View.VISIBLE,overlay.mapHost().getVisibility());
		assertEquals(View.VISIBLE,((View)field(overlay,"gateBlanket")).getVisibility());
		assertTrue(((View)field(overlay,"verificationGate")).getBackground() instanceof ColorDrawable);
		ViewGroup column=field(overlay,"gateColumn");
		for(int i=0;i<column.getChildCount();i++) column.getChildAt(i).performClick();
		assertEquals("Icon, title and button each open verification",3,actions.verifications);
		overlay.hideAccessGate(); assertEquals(View.GONE,((View)field(overlay,"verificationGate")).getVisibility());
		assertEquals(View.GONE,((View)field(overlay,"gateBlanket")).getVisibility());
		overlay.updateSettings(settings(false)); overlay.showLoadingGate(); overlay.showConsent();
		assertEquals(View.GONE,((View)field(overlay,"verificationGate")).getVisibility());
		assertEquals(View.VISIBLE,overlay.findViewById(R.id.friend_map_panel).getVisibility()); overlay.dispose();
	}
	@Test public void verificationGateNeverDispatchesTouchesIntoMap(){
		FriendMapOverlay overlay=overlay(true); int[] touches={0};
		View map=new View(context); map.setOnTouchListener((v,e)->{ touches[0]++; return true; }); overlay.mapHost().addView(map,new FrameLayout.LayoutParams(-1,-1));
		overlay.showVerificationGate(); layout(overlay,360,800);
		send(overlay.mapHost(),MotionEvent.ACTION_DOWN,10,10); send(overlay.mapHost(),MotionEvent.ACTION_MOVE,90,90);
		assertEquals(0,touches[0]); overlay.hideAccessGate();
		send(overlay.mapHost(),MotionEvent.ACTION_DOWN,10,10); assertTrue(touches[0]>0); overlay.dispose();
	}
	@Test public void actualMapDragOnlyShrinksHalfNearbyNotProgrammaticCamera(){
		FriendMapOverlay overlay=overlay(true); overlay.state().setHeight(MapSheetState.Height.HALF);
		overlay.onCameraMoved(); assertEquals(MapSheetState.Height.HALF,overlay.state().height());
		send(overlay.mapHost(),MotionEvent.ACTION_DOWN,10,10); send(overlay.mapHost(),MotionEvent.ACTION_MOVE,90,90);
		assertEquals(MapSheetState.Height.COLLAPSED,overlay.state().height());
		overlay.enterMapDefaults(); send(overlay.mapHost(),MotionEvent.ACTION_DOWN,10,10); send(overlay.mapHost(),MotionEvent.ACTION_MOVE,90,90);
		assertEquals(MapSheetState.Height.EXPANDED,overlay.state().height()); overlay.dispose();
	}
	@Test public void nonLiquidCardReusesShellWithoutOrphanGlassButtonAndHighKeepsEntry(){
		boolean old=GlobalUserPreferences.useIosLiquidNavigation; GlobalUserPreferences.useIosLiquidNavigation=false;
		try{
			FriendMapOverlay overlay=overlay(true); View shell=field(overlay,"privacyShell"),button=field(overlay,"privacyButton");
			assertEquals(View.VISIBLE,shell.getVisibility()); assertEquals(View.VISIBLE,button.getVisibility());
			button.performClick(); layout(overlay,360,800);
			assertEquals(MapSheetState.Height.HALF,overlay.state().height()); assertEquals(View.GONE,button.getVisibility());
			assertSame(shell,overlay.findViewById(R.id.friend_map_privacy).getParent()); assertTrue(shell.getWidth()>V.dp(48));
			overlay.setPrivacyExpanded(false,true); layout(overlay,360,800);
			assertEquals(V.dp(48),shell.getWidth()); assertEquals(View.VISIBLE,button.getVisibility()); overlay.dispose();
		}finally{ GlobalUserPreferences.useIosLiquidNavigation=old; }
	}
	@Test public void blankPanelSpaceDragsButScrollableContentRetainsItsGesture(){
		FriendMapOverlay overlay=overlay(true); overlay.showSettings(); layout(overlay,360,800);
		ViewGroup column=field(overlay,"panelColumn"); ScrollView scroll=field(overlay,"scroll");
		assertTrue("Settings must really scroll for this regression",scroll.canScrollVertically(1));
		int panelHeight=((View)overlay.findViewById(R.id.friend_map_panel)).getLayoutParams().height;
		float contentY=scroll.getTop()+Math.min(V.dp(80),scroll.getHeight()/2f);
		send(column,MotionEvent.ACTION_DOWN,V.dp(40),contentY); send(column,MotionEvent.ACTION_MOVE,V.dp(40),contentY-V.dp(60));
		assertEquals(panelHeight,overlay.findViewById(R.id.friend_map_panel).getLayoutParams().height);
		send(column,MotionEvent.ACTION_CANCEL,V.dp(40),contentY-V.dp(60));
		// Column padding is blank, not the ScrollView: a drag here must resize the panel.
		send(column,MotionEvent.ACTION_DOWN,V.dp(2),V.dp(100)); send(column,MotionEvent.ACTION_MOVE,V.dp(2),V.dp(180));
		assertTrue(overlay.findViewById(R.id.friend_map_panel).getLayoutParams().height<panelHeight);
		send(column,MotionEvent.ACTION_UP,V.dp(2),V.dp(180)); overlay.dispose();
	}
	@Test public void pendingMapEntryAppliesHighOnlyAfterGateClears(){
		FriendMapOverlay overlay=overlay(true); overlay.state().setHeight(MapSheetState.Height.HALF);
		overlay.showLoadingGate(); overlay.enterMapDefaults(); overlay.hideAccessGate();
		assertEquals(MapSheetState.Height.EXPANDED,overlay.state().height()); overlay.dispose();
	}
	@Test public void consentAndVerificationRemainUsableWithLargeTextPortraitAndLandscape(){
		Configuration original=new Configuration(context.getResources().getConfiguration());
		Configuration large=new Configuration(original); large.fontScale=1.6f; context.getResources().updateConfiguration(large,context.getResources().getDisplayMetrics());
		try{
			for(int[] size:new int[][]{{360,800},{800,360}}){
				FriendMapOverlay overlay=new FriendMapOverlay(context,actions);
				overlay.setNavigationInsets(V.dp(24),V.dp(80)); overlay.updateSettings(settings(false)); overlay.showConsent();
				layout(overlay,size[0],size[1]);
				ScrollView document=field(overlay,"scroll");
				assertTrue(consentDiagnostics(overlay),document.getHeight()>0);
				if(document.canScrollVertically(1)) assertFalse(consentDiagnostics(overlay),overlay.canSubmitConsent());
				toBottom(overlay); assertTrue(consentDiagnostics(overlay),overlay.canSubmitConsent());
				overlay.updateSettings(settings(true)); overlay.showVerificationGate(); layout(overlay,size[0],size[1]);
				View gate=field(overlay,"verificationGate"); assertTrue(gate.getBottom()<=overlay.getHeight()-V.dp(80));
				ScrollView gateScroll=(ScrollView)((ViewGroup)gate).getChildAt(0); gateScroll.fullScroll(View.FOCUS_DOWN);
				ViewGroup column=field(overlay,"gateColumn"); View action=column.getChildAt(column.getChildCount()-1);
				assertTrue(action.getBottom()-gateScroll.getScrollY()<=gateScroll.getHeight());
				overlay.hideAccessGate(); layout(overlay,size[0],size[1]);
				View shell=field(overlay,"privacyShell"),panel=overlay.findViewById(R.id.friend_map_panel);
				assertEquals(View.VISIBLE,shell.getVisibility()); assertTrue(shell.getBottom()<=panel.getTop()); overlay.dispose();
			}
		}finally{ context.getResources().updateConfiguration(original,context.getResources().getDisplayMetrics()); }
	}
	@Test public void firstVisibilityHasNoDefaultAndEveryNavigationPathRemainsLocked(){
		FriendMapOverlay overlay=overlay(true); MapModels.Settings first=settings(true); first.visibility="public"; first.visibilityConfirmed=false;
		overlay.updateSettings(first); overlay.hideAccessGate(); layout(overlay,360,800);
		assertEquals(MapSheetState.Page.VISIBILITY,overlay.state().page());
		assertNull(findText(field(overlay,"body"),context.getString(R.string.map_ui_stop_service)));
		Button confirm=(Button)findText(overlay,context.getString(R.string.map_presence_visibility_continue));
		assertFalse(confirm.isEnabled()); confirm.performClick(); assertNull(actions.confirmed);
		assertFalse(hasSelectedLabel(field(overlay,"body")));
		overlay.enterMapDefaults(); overlay.showSettings(); overlay.showPin(); overlay.showPerson(new MapModels.Point());
			assertTrue(overlay.findViewById(R.id.friend_map_canvas).getImportantForAccessibility()==View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
			assertTrue(overlay.onBackPressed()); overlay.state().setHeight(MapSheetState.Height.COLLAPSED);
		assertEquals(MapSheetState.Page.VISIBILITY,overlay.state().page()); assertEquals(MapSheetState.Height.EXPANDED,overlay.state().height());
		assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_AUTO,overlay.findViewById(R.id.friend_map_panel).getImportantForAccessibility());
		((View)findText(field(overlay,"body"),context.getString(R.string.map_ui_everyone)).getParent()).performClick();
		assertNull(actions.confirmed); assertNull(actions.changed);
		confirm=(Button)findText(overlay,context.getString(R.string.map_presence_visibility_continue)); assertTrue(confirm.isEnabled());
		assertNull("Selecting pending public must not create a stop shortcut",findText(field(overlay,"body"),context.getString(R.string.map_ui_stop_service)));
		confirm.performClick(); assertEquals("public",actions.confirmed); overlay.dispose();
	}
	@Test public void restrictedChoicesOnlyShowNoticeAndExistingPrivacyHasExplicitRetention(){
		for(String existing:new String[]{"hidden","friends"}){
			FriendMapOverlay overlay=overlay(true); MapModels.Settings first=settings(true); first.visibility=existing; first.visibilityConfirmed=false;
			overlay.updateSettings(first); overlay.showVisibilityGate(); layout(overlay,360,800);
			assertFalse(hasSelectedLabel(field(overlay,"body")));
			assertFalse(((Button)findText(overlay,context.getString(R.string.map_presence_visibility_continue))).isEnabled());
			int previous=actions.visibilityNotices;
			TextView restricted=(TextView)findText(field(overlay,"body"),context.getString(R.string.map_ui_mutual));
			assertTrue(restricted.getAlpha()<1f); assertNotNull(restricted.getCompoundDrawablesRelative()[0]);
			View restrictedCard=(View)restricted.getParent(); assertTrue(restrictedCard.isEnabled());
			assertTrue(restrictedCard.getContentDescription().toString().contains("此选项仅赞助者可选"));
			restrictedCard.performClick();
			((View)findText(field(overlay,"body"),context.getString(R.string.map_ui_invisible)).getParent()).performClick();
			assertEquals(previous+2,actions.visibilityNotices); assertNull(actions.changed); assertNull(actions.confirmed);
			assertNotNull(findText(overlay,"此选项仅赞助者可选"));
			String label=context.getString(R.string.map_presence_visibility_keep,context.getString("hidden".equals(existing)?R.string.map_ui_invisible:R.string.map_ui_mutual));
			View keep=findText(field(overlay,"body"),label); assertNotNull(keep);
			assertFalse(hasSelectedLabel(field(overlay,"body"))); assertTrue(keep.performClick()); assertEquals(existing,actions.confirmed);
			assertNull(actions.changed); assertNull(findText(field(overlay,"body"),context.getString(R.string.map_ui_stop_appearance)));
			actions.confirmed=null; overlay.setBusy(true); keep.performClick(); assertNull(actions.confirmed);
			overlay.setBusy(false); first.visibility="public"; overlay.updateSettings(first);
			assertNull(findText(field(overlay,"body"),label)); keep.performClick(); assertNull(actions.confirmed);
			overlay.dispose();
		}
	}
	@Test public void sponsorCanExplicitlyChooseHiddenAndRefreshClearsUnsubmittedDecision(){
		FriendMapOverlay overlay=overlay(true); MapModels.Settings first=settings(true); first.visibilityConfirmed=false;
		first.capabilities=new MapModels.Capabilities(); first.capabilities.canChooseVisibility=true;
		overlay.updateSettings(first); overlay.showVisibilityGate();
		((View)findText(field(overlay,"body"),context.getString(R.string.map_ui_invisible)).getParent()).performClick();
		findText(overlay,context.getString(R.string.map_presence_visibility_continue)).performClick(); assertEquals("hidden",actions.confirmed);
		overlay.updateSettings(first); assertFalse(((Button)findText(overlay,context.getString(R.string.map_presence_visibility_continue))).isEnabled()); overlay.dispose();
	}
	@Test public void visibilityGateShowsNeutralBasemapWithoutEscapeOrRetentionShortcuts(){
			FriendMapOverlay overlay=overlay(true); MapModels.Settings first=settings(true); first.visibility="public"; first.visibilityConfirmed=false;
			overlay.updateSettings(first); overlay.showVisibilityGate(); View source=new View(context); overlay.mapHost().addView(source,new FrameLayout.LayoutParams(-1,-1)); overlay.setSampleSource(source); layout(overlay,360,800);
			assertEquals(View.GONE,((View)field(overlay,"gateBlanket")).getVisibility());
			assertEquals(View.VISIBLE,overlay.findViewById(R.id.friend_map_canvas).getVisibility());
			assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS,overlay.findViewById(R.id.friend_map_canvas).getImportantForAccessibility());
			ViewGroup body=field(overlay,"body");
				assertNull(findText(body,context.getString(R.string.map_ui_stop_appearance)));
				assertNull(findText(body,context.getString(R.string.map_ui_stop_service)));
				assertNull(findText(body,context.getString(R.string.map_presence_visibility_keep,context.getString(R.string.map_ui_everyone))));
			overlay.dispose();
		}
	@Test public void cityPrecisionIsLockedVisuallyButClickOnlyShowsSponsorNotice(){
			FriendMapOverlay overlay=overlay(true); MapModels.Settings ready=settings(true); ready.visibilityConfirmed=true;
			ready.precisionLevel="5km"; overlay.updateSettings(ready); overlay.hideAccessGate(); overlay.showSettings(); ((View)findText(field(overlay,"body"),context.getString(R.string.map_ui_precision)).getParent()).performClick(); layout(overlay,360,800);
			View city=findText(field(overlay,"body"),context.getString(R.string.map_ui_city_precision)); assertNotNull(city);
			View card=(View)city.getParent(); assertTrue(card.isEnabled()); assertTrue(((TextView)city).getAlpha()<1f);
			int notices=actions.cityPrecisionNotices; card.performClick(); assertEquals(notices+1,actions.cityPrecisionNotices); assertNull(actions.precision);
			overlay.dispose();
		}
		@Test public void failureAndVerificationGatesPermitWithdrawalButChoiceGateDoesNot(){
		FriendMapOverlay overlay=overlay(true); MapModels.Settings ready=settings(true); ready.visibility="public";
		overlay.updateSettings(ready); overlay.showErrorGate("地图不可用");
		View withdrawal=findText(field(overlay,"gateColumn"),context.getString(R.string.map_ui_withdraw_location));
		assertNotNull(withdrawal); assertTrue(withdrawal.performClick()); assertEquals(1,actions.stops);
		ready.babyVerified=false; overlay.updateSettings(ready); overlay.showVerificationGate();
		withdrawal=findText(field(overlay,"gateColumn"),context.getString(R.string.map_ui_withdraw_location));
		assertNotNull(withdrawal); withdrawal.performClick(); assertEquals(2,actions.stops);
		ready.babyVerified=true; ready.visibilityConfirmed=false; overlay.updateSettings(ready); overlay.showVisibilityGate();
		assertNull(findText(field(overlay,"body"),context.getString(R.string.map_ui_withdraw_location)));
		ready.visibility="hidden"; overlay.updateSettings(ready); overlay.showErrorGate("地图不可用");
		assertNull(findText(field(overlay,"gateColumn"),context.getString(R.string.map_ui_withdraw_location)));
		overlay.dispose();
	}
	@Test public void recoveryGateAllowsWithdrawalWithoutSettingsAndFullStopOnlyWithCapability(){
		FriendMapOverlay overlay=new FriendMapOverlay(context,actions); layout(overlay,360,800);
		View gate=field(overlay,"gateColumn"); String withdraw=context.getString(R.string.map_ui_withdraw_location),stop=context.getString(R.string.map_ui_stop_service);
		overlay.showLoadingGate(); assertNull(findText(gate,withdraw)); assertNull(findText(gate,stop));
		overlay.showErrorGate("Timeout"); assertNull(findText(gate,stop));
		View old=findText(gate,withdraw); assertNotNull(old); old.performClick(); assertEquals(1,actions.stops);
		overlay.showVerificationGate(); findText(gate,withdraw).performClick(); assertEquals(2,actions.stops);
		assertNull(findText(gate,stop)); assertEquals(View.VISIBLE,((View)field(overlay,"gateBlanket")).getVisibility());
		MapModels.Settings value=settings(true); value.babyVerified=false;
		value.capabilities=new MapModels.Capabilities(); value.capabilities.canStopService=true;
		overlay.updateSettings(value); overlay.showVerificationGate(); assertNull(findText(gate,withdraw));
		findText(gate,stop).performClick(); assertEquals(1,actions.serviceStops);
		overlay.showErrorGate("Timeout"); View full=findText(gate,stop); full.performClick(); assertEquals(2,actions.serviceStops);
		overlay.setBusy(true); full.performClick(); assertEquals(2,actions.serviceStops);
		overlay.setBusy(false); overlay.showLoadingGate(); old.performClick(); full.performClick();
		assertEquals(2,actions.serviceStops); assertEquals(2,actions.stops); assertNull(findText(gate,stop)); overlay.dispose();
	}
	@Test public void appearanceHasNoTogglesPreservesAnonymousAndStopsEvenWhenAlreadyHidden(){
		for(String visibility:new String[]{"public","friends","hidden"}){
			FriendMapOverlay overlay=overlay(true); MapModels.Settings ready=settings(true); ready.visibility=visibility; ready.anonymous=true;
			ready.capabilities=new MapModels.Capabilities(); ready.capabilities.canStopService=true;
			overlay.updateSettings(ready); overlay.hideAccessGate(); overlay.showSettings(); layout(overlay,360,800);
			View body=field(overlay,"body"); assertNull(findSwitch(body));
			assertNull(findText(body,context.getString(R.string.map_ui_appear_on_map)));
			assertNull(findText(body,context.getString(R.string.map_ui_anonymous)));
			assertNull(findText(body,context.getString(R.string.map_ui_stop_appearance)));
			Button stop=(Button)findText(body,context.getString(R.string.map_ui_stop_service)); assertNotNull(stop); assertTrue(stop.isEnabled());
			int previous=actions.serviceStops; stop.performClick(); assertEquals(previous+1,actions.serviceStops); assertEquals(0,actions.stops);
			assertTrue("Removing the toggle must not change stored server anonymity",ready.anonymous);
			overlay.setBusy(true); stop=(Button)findText(field(overlay,"body"),context.getString(R.string.map_ui_stop_service)); assertFalse(stop.isEnabled());
			stop.performClick(); assertEquals(previous+1,actions.serviceStops); overlay.dispose();
		}
	}
	@Test @Config(qualifiers="w360dp-h800dp-mdpi") public void savedPublicPickerHasOrdinaryReachableStopButtonButOtherSavedChoicesDoNot(){
		var lifecycle=Robolectric.buildActivity(Activity.class); Activity activity=lifecycle.get(); activity.setTheme(R.style.Theme_Mastodon_Dark);
		lifecycle.setup(); FriendMapOverlay overlay=new FriendMapOverlay(activity,actions); activity.setContentView(overlay); lifecycle.visible();
		try{
			MapModels.Settings ready=settings(true); ready.visibility="public";
			ready.capabilities=new MapModels.Capabilities(); ready.capabilities.canStopService=true;
			overlay.updateSettings(ready); overlay.hideAccessGate(); overlay.showSettings();
			((View)findText(field(overlay,"body"),context.getString(R.string.map_ui_visibility)).getParent()).performClick();
			// A scrolling child's touch-UP posts its click; a detached View cannot run that posted action.
			ShadowLooper.idleMainLooper(300,TimeUnit.MILLISECONDS);
			Button stop=(Button)findText(field(overlay,"body"),context.getString(R.string.map_ui_stop_service)); assertNotNull(stop);
			assertTrue("Pointer input must exercise an attached window",overlay.isAttachedToWindow()); assertTrue(stop.isShown());
			assertEquals(MapSheetState.Page.VISIBILITY,overlay.state().page()); assertEquals(View.VISIBLE,stop.getVisibility()); assertTrue(stop.isEnabled());
			assertEquals(View.VISIBLE,overlay.findViewById(R.id.friend_map_panel).getVisibility());
			assertTrue(stop.getWidth()>0); assertTrue(stop.getHeight()>=V.dp(48));
			assertNotEquals(org.joinmastodon.android.ui.utils.UiUtils.getThemeColor(context,R.attr.colorM3Error),stop.getCurrentTextColor());
			Rect visible=new Rect(); assertTrue("The saved-public action must be in the real scroll viewport",stop.getLocalVisibleRect(visible));
			assertEquals(stop.getWidth(),visible.width()); assertEquals(stop.getHeight(),visible.height());
			Rect hit=new Rect(0,0,stop.getWidth(),stop.getHeight()); overlay.offsetDescendantRectToMyCoords(stop,hit);
			int[] delivered=new int[2]; stop.setOnTouchListener((view,event)->{
				if(event.getActionMasked()==MotionEvent.ACTION_DOWN) delivered[0]++;
				if(event.getActionMasked()==MotionEvent.ACTION_UP) delivered[1]++;
				return false; // Observe only: retain normal button/ScrollView touch handling.
			});
			long downTime=SystemClock.uptimeMillis();
			MotionEvent down=MotionEvent.obtain(downTime,downTime,MotionEvent.ACTION_DOWN,hit.exactCenterX(),hit.exactCenterY(),0);
			MotionEvent up=MotionEvent.obtain(downTime,downTime+16,MotionEvent.ACTION_UP,hit.exactCenterX(),hit.exactCenterY(),0);
			try{
				assertTrue("The full overlay must accept pointer DOWN",overlay.dispatchTouchEvent(down));
				assertTrue("The full overlay must accept pointer UP",overlay.dispatchTouchEvent(up));
			}finally{ down.recycle(); up.recycle(); }
			ShadowLooper.idleMainLooper();
			assertArrayEquals("Both events must reach the real stop button",new int[]{1,1},delivered);
			assertEquals("A pointer tap must invoke full stop exactly once",1,actions.serviceStops); assertEquals(0,actions.stops);
			for(String value:new String[]{"friends","hidden"}){
				ready.visibility=value; overlay.updateSettings(ready);
				assertNull(findText(field(overlay,"body"),context.getString(R.string.map_ui_stop_service)));
			}
		}finally{ overlay.dispose(); lifecycle.pause().stop().destroy(); }
	}
	@Test public void oldServerShowsDisabledStopAndDistinctSafeWithdrawalInsteadOfFakeReset(){
		FriendMapOverlay overlay=overlay(true); MapModels.Settings ready=settings(true); ready.visibility="public";
		overlay.updateSettings(ready); overlay.hideAccessGate(); overlay.showSettings(); layout(overlay,360,800);
		Button stop=(Button)findText(field(overlay,"body"),context.getString(R.string.map_ui_stop_service)); assertNotNull(stop); assertFalse(stop.isEnabled());
		assertNotNull(findText(field(overlay,"body"),context.getString(R.string.map_ui_stop_service_unsupported)));
		stop.performClick(); assertEquals(0,actions.serviceStops); assertEquals(0,actions.stops);
		findText(field(overlay,"body"),context.getString(R.string.map_ui_withdraw_location)).performClick(); assertEquals(1,actions.stops);
		((View)findText(field(overlay,"body"),context.getString(R.string.map_ui_visibility)).getParent()).performClick(); layout(overlay,360,800);
		stop=(Button)findText(field(overlay,"body"),context.getString(R.string.map_ui_stop_service)); assertNotNull(stop); assertFalse(stop.isEnabled());
		assertEquals(0,actions.serviceStops); assertTrue(ready.consent.accepted); overlay.dispose();
	}
	private MapModels.Point person(int n){
		MapModels.Point point=new MapModels.Point(); point.id="p"+n; point.lat=30; point.lng=110; point.precisionLevel="1km";
		point.account=new MapModels.Account(); point.account.id="u"+n; point.account.displayName="Example "+n;
		return point;
	}
	@Test @Config(sdk=35) public void listIsVirtualizedPreservesItsAnchorAndDistinguishesCountsFromLoading(){
		FriendMapOverlay overlay=overlay(true); RecyclerView list=field(overlay,"nearbyList");
		TextView summary=field(overlay,"panelSummary");
		assertNull(findText(overlay,context.getString(R.string.map_ui_empty_title)));
		List<MapModels.Point> all=new ArrayList<>(); for(int i=0;i<1000;i++) all.add(person(i));
		all.add(all.get(42)); overlay.setPoints(all); overlay.setReadState(false,true,false,false,0); layout(overlay,360,800);
		assertTrue(summary.getText().toString().contains(context.getString(R.string.map_render_loaded,1000)));
		assertEquals(1001,list.getAdapter().getItemCount()); assertTrue(list.getChildCount()>0 && list.getChildCount()<30);
		assertTrue(list.canScrollVertically(1));
		overlay.setReadState(true,false,false,false,1234567); layout(overlay,360,800);
		assertEquals(context.getString(R.string.map_render_in_view,1000),summary.getText().toString());
		int events=actions.panels; overlay.setReadState(true,false,false,false,1234567); assertEquals(events,actions.panels);
		LinearLayoutManager manager=(LinearLayoutManager)list.getLayoutManager();
		manager.scrollToPositionWithOffset(500,0); layout(overlay,360,800);
		assertNotNull(findText(list,"Example 499"));
		all.add(0,person(1001)); overlay.setPoints(all); layout(overlay,360,800);
		assertEquals(501,manager.findFirstVisibleItemPosition()); assertNotNull(findText(list,"Example 499"));
		all.get(500).account.displayName="Changed"; overlay.setPoints(all); layout(overlay,360,800);
		assertNotNull(findText(list,"Changed")); assertNull(findText(list,"Example 499"));
		overlay.setReadState(true,true,true,false,1234567);
		assertTrue(summary.getText().toString().contains(context.getString(R.string.map_render_refreshing)));
		assertEquals(1002,list.getAdapter().getItemCount());
		overlay.clearPeople(); assertEquals(1,list.getAdapter().getItemCount()); assertNull(findText(list,"Changed"));
		overlay.dispose();
	}
	@Test @Config(sdk=35) public void incompleteOrFailedReadsNeverShowEmptyAndRetryDoesNotLocateOrPublish(){
		FriendMapOverlay overlay=overlay(true); TextView summary=field(overlay,"panelSummary");
		overlay.setReadState(false,false,false,true,0); layout(overlay,360,800);
		assertTrue(summary.isClickable()); assertTrue(summary.performClick()); assertEquals(1,actions.refreshes);
		findText(overlay,context.getString(R.string.map_render_load_area)).performClick(); assertEquals(2,actions.refreshes);
		assertEquals(0,actions.locations); assertEquals(0,actions.publishes);
		assertNull(findText(overlay,context.getString(R.string.map_ui_empty_title)));
		assertFalse(summary.getText().toString().contains(context.getString(R.string.map_render_in_view,0)));
		overlay.setReadState(true,false,false,false,0); layout(overlay,360,800);
		assertNotNull(findText(overlay,context.getString(R.string.map_ui_empty_title)));
		assertEquals(context.getString(R.string.map_render_in_view,0),summary.getText().toString());
		overlay.setReadState(true,false,false,true,0); layout(overlay,360,800);
		assertNull(findText(overlay,context.getString(R.string.map_ui_empty_title)));
		overlay.dispose();
	}
	@Test @Config(sdk=35) public void clusterHasIndependentBackAndResolvesOnlyCurrentMembers(){
		FriendMapOverlay overlay=overlay(true); RecyclerView list=field(overlay,"nearbyList");
		var a=person(1); var b=person(2); var c=person(3);
		overlay.setPoints(List.of(a,b,c)); overlay.setReadState(true,false,false,false,0);
		overlay.showCluster(List.of(person(3),a,b,b)); layout(overlay,360,800);
		assertEquals(3,list.getAdapter().getItemCount());
		assertEquals(context.getString(R.string.map_render_group_count,2),((TextView)field(overlay,"panelSummary")).getText().toString());
		assertNull(findText(overlay,"Example 3")); assertNotNull(findText(overlay,"Example 1"));
		actions.interactionAllowed=false;
		View row=list.findViewHolderForAdapterPosition(1).itemView;
		row.performClick(); findText(row,context.getString(R.string.map_ui_view_profile)).performClick(); overlay.showPerson(a);
		assertNull(actions.focused); assertNull(actions.profiled); assertEquals(MapSheetState.Page.NEARBY,overlay.state().page());
		actions.interactionAllowed=true;
		row.performClick(); assertSame(a,actions.focused);
		assertEquals(MapSheetState.Page.PERSON,overlay.state().page()); assertTrue(overlay.onBackPressed());
		assertEquals(3,list.getAdapter().getItemCount()); assertTrue(overlay.onBackPressed());
		assertEquals(4,list.getAdapter().getItemCount()); assertEquals(MapSheetState.Page.NEARBY,overlay.state().page());
		overlay.dispose();
	}
	@Test @Config(sdk=35) public void anonymizingOrWithdrawingInvalidatesRowsDetailsProfilesAndSnapshotsImmediately(){
		FriendMapOverlay overlay=overlay(true); RecyclerView list=field(overlay,"nearbyList");
		var point=person(1); overlay.setPoints(List.of(point)); overlay.setReadState(true,false,false,false,123);
		layout(overlay,360,800); View row=list.findViewHolderForAdapterPosition(1).itemView;
		View oldAction=findText(row,context.getString(R.string.map_ui_view_profile)); assertNotNull(oldAction);
		overlay.showPerson(point); layout(overlay,360,800);
		View oldDetail=findText(field(overlay,"body"),context.getString(R.string.map_ui_view_profile)); assertNotNull(oldDetail);
		ImageView oldAvatar=field(overlay,"detailAvatar");
		point.anonymous=true; overlay.setPoints(List.of(point)); assertNull(oldAvatar.getDrawable());
		assertEquals(MapSheetState.Page.NEARBY,overlay.state().page()); assertNull(findText(overlay,"Example 1"));
		oldAction.performClick(); oldDetail.performClick(); assertNull(actions.profiled);
		var replacement=person(2); overlay.setPoints(List.of(replacement)); overlay.showPerson(replacement);
		View source=new View(context); overlay.setSampleSource(source);
		android.graphics.Bitmap frame=android.graphics.Bitmap.createBitmap(8,8,android.graphics.Bitmap.Config.ARGB_8888);
		overlay.setSnapshot(frame); overlay.clearPeople(); overlay.setSnapshot(frame);
		assertNull(field(overlay,"sampleSource")); assertNull(field(overlay,"sdkSnapshot")); assertNull(field(overlay,"selectedId"));
		assertNull(findText(overlay,"Example 2")); overlay.showPerson(replacement);
		assertEquals(MapSheetState.Page.NEARBY,overlay.state().page());
		overlay.showVerificationGate(); overlay.setPoints(List.of(point)); overlay.hideAccessGate();
		assertEquals(1,list.getAdapter().getItemCount()); frame.recycle(); overlay.dispose();
	}
	private MapModels.Group group(int n){
		var group=new MapModels.Group(); group.key="12/"+(6100+n)+"/2700"; group.count=100+n; group.exact=true;
		group.lat=2700.5*180/4096-90; group.lng=(6100.5+n)*180/4096-180; return group;
	}
	@Test @Config(sdk=35) public void overviewBoundsItsActionsSupportsEveryGroupAndNeverClaimsAnUncertainZero(){
		FriendMapOverlay overlay=overlay(true); RecyclerView list=field(overlay,"nearbyList"); TextView summary=field(overlay,"panelSummary");
		var one=person(1); overlay.setPoints(List.of(one)); overlay.setReadState(true,false,false,false,0);
		overlay.showPerson(one); ImageView avatar=field(overlay,"detailAvatar");
		android.graphics.Bitmap frame=android.graphics.Bitmap.createBitmap(8,8,android.graphics.Bitmap.Config.ARGB_8888);
		overlay.setSampleSource(new View(context)); overlay.setSnapshot(frame);
		List<MapModels.Group> groups=new ArrayList<>(); long total=1;
		for(int i=0;i<256;i++){ groups.add(group(i)); total+=groups.get(i).count; }
		overlay.setOverview(total,true,groups); layout(overlay,360,800);
		assertNull(field(overlay,"sdkSnapshot")); assertNull(avatar.getDrawable()); assertEquals(MapSheetState.Page.NEARBY,overlay.state().page());
		assertEquals(context.getString(R.string.map_render_in_view,total),summary.getText().toString());
		assertNotNull(findText(overlay,context.getString(R.string.map_render_overview))); assertEquals(2,list.getAdapter().getItemCount());
		List<Button> controls=new ArrayList<>(); collectButtons(list,controls); assertTrue(controls.size()<12);
		View old=findText(list,context.getString(R.string.map_render_view_members,1,100)); assertNotNull(old);
		String fifth=context.getString(R.string.map_render_view_members,5,104); assertNull(findText(list,fifth));
		findText(list,context.getString(R.string.map_render_next)).performClick(); layout(overlay,360,800);
		old.performClick(); assertNull(actions.opened); findText(list,fifth).performClick(); assertSame(groups.get(4),actions.opened);
		assertNull(actions.focused); assertNull(actions.profiled);
		overlay.setOverview(total,false,groups); layout(overlay,360,800);
		assertEquals(context.getString(R.string.map_render_estimate,total),summary.getText().toString());
		overlay.setReadState(false,false,false,false,0);
		assertEquals(context.getString(R.string.map_render_estimate_loaded,total),summary.getText().toString());
		overlay.setPoints(List.of()); overlay.setOverview(0,false,List.of()); overlay.setReadState(true,false,false,false,0); layout(overlay,360,800);
		assertEquals(context.getString(R.string.map_render_uncertain),summary.getText().toString());
		assertNull(findText(overlay,context.getString(R.string.map_ui_empty_title))); assertEquals(1,list.getAdapter().getItemCount());
		overlay.setOverview(0,true,List.of()); layout(overlay,360,800);
		assertEquals(context.getString(R.string.map_render_in_view,0),summary.getText().toString());
		assertNotNull(findText(overlay,context.getString(R.string.map_ui_empty_title))); frame.recycle(); overlay.dispose();
	}
	@Test @Config(sdk=35) public void membersHaveIndependentIdentityPagingAndBackAndCannotSurviveRevocation(){
		FriendMapOverlay overlay=overlay(true); RecyclerView list=field(overlay,"nearbyList");
		var a=group(1); var b=group(2); var c=group(3); var pin=person(50);
		overlay.setPoints(List.of(pin)); overlay.setOverview(307,true,List.of(a,b,c)); overlay.setReadState(true,false,false,false,0);
		overlay.showOverviewCluster(List.of(b,c)); layout(overlay,360,800);
		assertEquals(1,list.getAdapter().getItemCount()); assertNull(findText(list,context.getString(R.string.map_render_view_members,1,101)));
		View groupAction=findText(list,context.getString(R.string.map_render_view_members,1,102)); groupAction.performClick(); assertSame(b,actions.opened);
		var first=person(1); overlay.showOverviewPage(List.of(first,first),102,false,true); layout(overlay,360,800);
		assertEquals(2,list.getAdapter().getItemCount()); assertNull(findText(overlay,"Example 50"));
		assertNotNull(findText(overlay,context.getString(R.string.map_render_members,102,1)));
		View next=findText(list,context.getString(R.string.map_render_next)); next.performClick(); assertEquals(1,actions.pages);
		View row=list.findViewHolderForAdapterPosition(1).itemView; assertTrue(row.getContentDescription().toString().contains(context.getString(R.string.map_render_details,"Example 1")));
		row.performClick(); assertSame(first,actions.focused); assertEquals(MapSheetState.Page.PERSON,overlay.state().page());
		View detail=findText(field(overlay,"body"),context.getString(R.string.map_ui_view_profile)); ImageView oldAvatar=field(overlay,"detailAvatar");
		var second=person(2); overlay.showOverviewPage(List.of(second),102,true,false); layout(overlay,360,800);
		assertNull(row.getContentDescription()); assertNull(oldAvatar.getDrawable()); assertNull(findText(overlay,"Example 1"));
		detail.performClick(); next.performClick(); assertEquals(1,actions.pages); assertNull(actions.profiled);
		findText(list,context.getString(R.string.map_render_previous)).performClick(); assertEquals(0,actions.pages);
		overlay.setPoints(List.of(person(51))); layout(overlay,360,800); assertNotNull(findText(list,"Example 2"));
		findText(list,context.getString(R.string.map_ui_view_profile)).performClick(); assertSame(second,actions.profiled);
		overlay.showPerson(second); assertTrue(overlay.onBackPressed()); assertEquals(0,actions.closed);
		assertTrue(overlay.onBackPressed()); assertEquals(1,actions.closed); assertEquals(1,list.getAdapter().getItemCount());
		assertTrue(overlay.onBackPressed()); assertEquals(2,list.getAdapter().getItemCount());
		overlay.showOverviewPage(List.of(second),102,true,false); overlay.dismissOverviewPage(); assertEquals(1,actions.closed);
		overlay.showOverviewPage(List.of(first),102,false,true); overlay.showPerson(first); overlay.showLoadingGate();
		assertNull(field(overlay,"memberPage")); assertNull(field(overlay,"overview")); assertEquals(1,list.getAdapter().getItemCount());
		overlay.showOverviewPage(List.of(second),102,true,false); overlay.hideAccessGate(); layout(overlay,360,800);
		actions.opened=null; groupAction.performClick(); assertNull(actions.opened); assertNull(findText(overlay,"Example 2")); overlay.dispose();
	}
	@Test @Config(sdk=35) public void explicitPublishCannotBeConfusedWithCenterRefreshOrCameraCallbacks(){
		FriendMapOverlay overlay=overlay(true); MapModels.Settings ready=settings(true);
		ready.visibility="public"; ready.locationMode="device"; overlay.updateSettings(ready);
		View center=field(overlay,"centerButton"),refresh=field(overlay,"refreshButton");
		assertEquals(context.getString(R.string.map_render_center_accessible),center.getContentDescription());
		assertEquals(context.getString(R.string.map_render_refresh),refresh.getContentDescription());
		center.performClick(); refresh.performClick(); assertEquals(1,actions.locations); assertEquals(1,actions.refreshes); assertEquals(0,actions.publishes);
		overlay.onCameraMoved(); assertEquals(0,actions.gestures);
		send(overlay.mapHost(),MotionEvent.ACTION_DOWN,10,10); send(overlay.mapHost(),MotionEvent.ACTION_MOVE,90,90);
		send(overlay.mapHost(),MotionEvent.ACTION_MOVE,110,110); assertEquals(1,actions.gestures);
		overlay.showSettings(); View publish=findText(field(overlay,"body"),context.getString(R.string.map_render_publish));
		assertNotNull(publish); publish.performClick(); assertEquals(1,actions.publishes);
		ready.visibility="hidden"; overlay.updateSettings(ready); publish.performClick(); assertEquals(1,actions.publishes);
		assertNull(findText(field(overlay,"body"),context.getString(R.string.map_render_publish)));
		ready.visibility="public"; ready.locationMode="pinned"; overlay.updateSettings(ready);
		assertNull(findText(field(overlay,"body"),context.getString(R.string.map_render_publish))); overlay.dispose();
	}
	private android.widget.Switch findSwitch(View view){
		if(view instanceof android.widget.Switch control) return control;
		if(view instanceof ViewGroup group) for(int i=0;i<group.getChildCount();i++){ android.widget.Switch result=findSwitch(group.getChildAt(i)); if(result!=null) return result; }
		return null;
	}
	private View findText(View view,String text){
		if(view instanceof TextView label && text.contentEquals(label.getText())) return view;
		if(view instanceof ViewGroup group) for(int i=0;i<group.getChildCount();i++){ View result=findText(group.getChildAt(i),text); if(result!=null) return result; }
		return null;
	}
	private boolean hasSelectedLabel(View view){
		if(view instanceof TextView label && label.getText().toString().contains("✓")) return true;
		if(view instanceof ViewGroup group) for(int i=0;i<group.getChildCount();i++) if(hasSelectedLabel(group.getChildAt(i))) return true;
		return false;
	}
	private void collectButtons(View view,List<Button> buttons){
		if(view instanceof Button button) buttons.add(button);
		if(view instanceof ViewGroup group) for(int i=0;i<group.getChildCount();i++) collectButtons(group.getChildAt(i),buttons);
	}
	private void send(View view,int action,float x,float y){
		MotionEvent event=MotionEvent.obtain(1,2,action,x,y,0); try{ view.dispatchTouchEvent(event); }finally{ event.recycle(); }
	}
	private static final class RecordingActions implements FriendMapOverlay.Actions{
		int consents,refreshes,verifications,visibilityNotices,cityPrecisionNotices,stops,serviceStops;
		String confirmed,changed;
		public void confirmVisibility(String value){ confirmed=value; }
		public void visibilitySponsor(){ visibilityNotices++; }
		public void cityPrecisionSponsor(){ cityPrecisionNotices++; }
		String precision;
		public void precision(String value){ precision=value; }
		public void stopAppearance(){ stops++; }
		public void stopService(){ serviceStops++; }
		int panels,locations,publishes,gestures;
		MapModels.Point focused,profiled;
		MapModels.Group opened;
		int pages,closed;
		public void onOverviewClick(MapModels.Group group){ opened=group; }
		public void overviewPage(boolean next){ pages+=next ? 1 : -1; }
		public void closeOverviewPage(){ closed++; }
		boolean interactionAllowed=true;
		public boolean canInteract(MapModels.Point point){ return interactionAllowed; }
		public void refresh(){ refreshes++; } public void locate(){ locations++; } public void visibility(String value){ changed=value; }
		public void publishLocation(){ publishes++; } public void onMapGesture(){ gestures++; }
		public void anonymous(boolean value){} public void provider(String value){} public void useDeviceLocation(){} public void beginPin(){}
		public void confirmPin(){} public void cancelPin(){} public void consent(){ consents++; } public void privacy(){}
		public void verification(){ verifications++; } public void sponsor(){} public void profile(MapModels.Point point){ profiled=point; }
		public void focus(MapModels.Point point){ focused=point; } public void panelChanged(int top,int bottom){ panels++; }
	}
}
