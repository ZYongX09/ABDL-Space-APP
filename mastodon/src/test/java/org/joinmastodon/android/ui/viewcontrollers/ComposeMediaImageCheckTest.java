package org.joinmastodon.android.ui.viewcontrollers;

import static org.junit.Assert.*;

import android.app.Activity;
import android.app.Application;
import android.app.DialogFragment;
import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.TextView;

import org.joinmastodon.android.MastodonApp;
import org.joinmastodon.android.R;
import org.joinmastodon.android.api.requests.statuses.UploadAttachment;
import org.joinmastodon.android.fragments.ComposeFragment;
import org.joinmastodon.android.model.InstanceV1;
import org.joinmastodon.android.nsfw.NsfwDetector;
import org.joinmastodon.android.ui.views.ReorderableLinearLayout;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.annotation.LooperMode;
import org.robolectric.annotation.RealObject;
import org.robolectric.shadow.api.Shadow;
import org.robolectric.shadows.ShadowLooper;
import org.robolectric.shadows.ShadowToast;
import org.robolectric.util.ReflectionHelpers;
import org.robolectric.util.ReflectionHelpers.ClassParameter;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import me.grishka.appkit.imageloader.ViewImageLoader;
import me.grishka.appkit.imageloader.requests.ImageLoaderRequest;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=28, application=Application.class, shadows={ComposeMediaImageCheckTest.LocalImageChecks.class,
		ComposeMediaImageCheckTest.LocalUploads.class, ComposeMediaImageCheckTest.NoThumbnails.class})
@LooperMode(LooperMode.Mode.PAUSED)
public class ComposeMediaImageCheckTest{
	private static final String AUTHORITY="compose-media.test", ACCOUNT_ID="offline-composer";
	private Uri first, second;
	private ActivityController<Activity> host;
	private MediaFragment fragment;

	/** Exercise the native lifecycle and actual controller without loading the rest of the editor. */
	public static class MediaFragment extends ComposeFragment{
		final ComposeMediaViewController media=ReflectionHelpers.getField(this, "mediaViewController");
		int publishUpdates, pollUpdates;

		@Override public void onCreate(Bundle state){
			Shadow.directlyOn(this, DialogFragment.class, "onCreate", ClassParameter.from(Bundle.class, state));
			instance=new InstanceV1();
		}
		@Override public View onCreateView(LayoutInflater inflater, ViewGroup parent, Bundle state){
			HorizontalScrollView scroller=new HorizontalScrollView(getActivity());
			scroller.setId(R.id.attachments_scroller);
			scroller.setVisibility(View.GONE);
			ReorderableLinearLayout children=new ReorderableLinearLayout(getActivity());
			children.setId(R.id.attachments);
			scroller.addView(children, new HorizontalScrollView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 200));
			media.setView(scroller, state);
			return scroller;
		}
		@Override public void onViewCreated(View view, Bundle state){}
		@Override protected void onShown(){}
		@Override public String getAccountID(){ return ACCOUNT_ID; }
		@Override public void updatePublishButtonState(){ publishUpdates++; }
		@Override public void updateMediaPollStates(){ pollUpdates++; }
	}

	public static class Images extends ContentProvider{
		@Override public boolean onCreate(){ return true; }
		@Override public String getType(Uri uri){ return "audio".equals(uri.getLastPathSegment()) ? "audio/mpeg" : "image/png"; }
		@Override public Cursor query(Uri uri, String[] projection, String selection, String[] args, String sort){
			MatrixCursor result=new MatrixCursor(projection);
			result.addRow(new Object[]{1234});
			return result;
		}
		@Override public Uri insert(Uri uri, ContentValues values){ throw new UnsupportedOperationException(); }
		@Override public int delete(Uri uri, String selection, String[] args){ throw new UnsupportedOperationException(); }
		@Override public int update(Uri uri, ContentValues values, String selection, String[] args){ throw new UnsupportedOperationException(); }
	}

	@Implements(NsfwDetector.class)
	public static class LocalImageChecks{
		static final Map<Uri, NsfwDetector.Callback> pending=new HashMap<>();
		@Implementation protected static void checkImage(Context context, Uri uri, NsfwDetector.Callback callback){
			assertSame(RuntimeEnvironment.getApplication(), context);
			assertNull(pending.put(uri, callback));
		}
		static void postResult(Uri uri, float score, boolean blocked){
			NsfwDetector.Callback callback=pending.remove(uri);
			assertNotNull(callback);
			new Handler(Looper.getMainLooper()).post(()->callback.onResult(score, blocked));
		}
	}

	@Implements(UploadAttachment.class)
	public static class LocalUploads{
		static final List<Uri> started=new ArrayList<>();
		static final List<Boolean> sensitivity=new ArrayList<>();
		@RealObject UploadAttachment request;
		@Implementation protected UploadAttachment exec(String account){
			assertEquals(ACCOUNT_ID, account);
			started.add(ReflectionHelpers.getField(request, "uri"));
			sensitivity.add(ReflectionHelpers.getField(request, "isNsfw"));
			return request;
		}
	}

	@Implements(ViewImageLoader.class)
	public static class NoThumbnails{
		@Implementation protected static void load(ImageView view, Drawable placeholder, ImageLoaderRequest request){}
	}

	@Before public void setUp(){
		first=image("first");
		second=image("second");
		MastodonApp.context=RuntimeEnvironment.getApplication();
		LocalImageChecks.pending.clear();
		LocalUploads.started.clear();
		LocalUploads.sensitivity.clear();
		ShadowToast.reset();
		Robolectric.setupContentProvider(Images.class, AUTHORITY);
		host=Robolectric.buildActivity(Activity.class);
		host.get().setTheme(R.style.Theme_Mastodon_Light);
		host.setup();
		fragment=new MediaFragment();
		host.get().getFragmentManager().beginTransaction().add(android.R.id.content, fragment).commit();
		host.get().getFragmentManager().executePendingTransactions();
	}

	@After public void tearDown(){
		try{
			if(host!=null)
				host.close();
		}finally{
			LocalImageChecks.pending.clear();
			LocalUploads.started.clear();
			LocalUploads.sensitivity.clear();
			MastodonApp.context=null;
		}
	}

	@Test public void blockedResultRemovesItsExactThumbnailAndUpdatesControls(){
		add(first);
		View toRemove=attachments().getChildAt(0);
		add(second);
		View toKeep=attachments().getChildAt(1);
		int priorPublish=fragment.publishUpdates, priorPoll=fragment.pollUpdates;
		LocalImageChecks.postResult(first, .9f, true);
		ShadowLooper.idleMainLooper();

		assertNull(toRemove.getParent());
		assertSame(toKeep, attachments().getChildAt(0));
		assertEquals(1, fragment.media.getMediaAttachmentsCount());
		assertEquals(1, ShadowToast.shownToastCount());
		assertEquals(priorPublish+1, fragment.publishUpdates);
		assertEquals(priorPoll+1, fragment.pollUpdates);
		assertTrue(LocalUploads.started.isEmpty());
		LocalImageChecks.postResult(second, .9f, true);
		ShadowLooper.idleMainLooper();
		assertEquals(View.GONE, fragment.getView().getVisibility());
		assertTrue(fragment.media.isEmpty());
	}

	@Test public void blockedResultPostedBeforeDetachDoesNotTouchDetachedViews(){
		add(first);
		View oldThumbnail=attachments().getChildAt(0);
		LocalImageChecks.postResult(first, .9f, true);
		detach();
		int priorPublish=fragment.publishUpdates, priorPoll=fragment.pollUpdates;

		ShadowLooper.idleMainLooper();

		assertTrue(fragment.media.isEmpty());
		assertNotNull(oldThumbnail.getParent());
		assertEquals(priorPublish, fragment.publishUpdates);
		assertEquals(priorPoll, fragment.pollUpdates);
		assertEquals(0, ShadowToast.shownToastCount());
		assertTrue(LocalUploads.started.isEmpty());
	}

	@Test public void allowedResultWhileDetachedResumesOnTheNewView(){
		add(first);
		View oldThumbnail=attachments().getChildAt(0);
		detach();
		LocalImageChecks.postResult(first, .7f, false);
		ShadowLooper.idleMainLooper();
		assertTrue(LocalUploads.started.isEmpty());
		assertBadgeText(oldThumbnail, R.string.general_nsfw_checking);

		host.get().getFragmentManager().beginTransaction().attach(fragment).commit();
		host.get().getFragmentManager().executePendingTransactions();
		View newThumbnail=attachments().getChildAt(0);
		assertNotSame(oldThumbnail, newThumbnail);
		assertBadgeText(newThumbnail, R.string.general_sensitive_suspected);
		assertEquals(List.of(first), LocalUploads.started);
		assertEquals(List.of(true), LocalUploads.sensitivity);
	}

	@Test public void resultAfterPermanentDestructionDoesNotChangeTheDraft(){
		add(first);
		host.get().getFragmentManager().beginTransaction().remove(fragment).commit();
		host.get().getFragmentManager().executePendingTransactions();
		assertNull(fragment.getActivity());

		LocalImageChecks.postResult(first, .9f, true);
		ShadowLooper.idleMainLooper();

		assertEquals(1, fragment.media.getMediaAttachmentsCount());
		assertEquals(0, ShadowToast.shownToastCount());
		assertTrue(LocalUploads.started.isEmpty());
	}

	@Test public void outOfOrderApprovalDoesNotUploadAnUncheckedEarlierImage(){
		add(first);
		add(second);
		LocalImageChecks.postResult(second, .1f, false);
		ShadowLooper.idleMainLooper();
		assertEquals(List.of(second), LocalUploads.started);
		assertEquals(List.of(false), LocalUploads.sensitivity);

		LocalImageChecks.postResult(first, .9f, true);
		ShadowLooper.idleMainLooper();
		assertEquals(List.of(second), LocalUploads.started);
		assertEquals(1, fragment.media.getMediaAttachmentsCount());
	}

	@Test public void firstNonImageBeginsUploadWithoutASecondAttachment(){
		Uri audio=image("audio");
		assertTrue(fragment.media.addMediaAttachment(audio, null));
		assertEquals(List.of(audio), LocalUploads.started);
		assertTrue(LocalImageChecks.pending.isEmpty());
	}

	@Test public void queuedNonImageStartsWithoutAllowingAnUncheckedImageToUpload(){
		add(first);
		Uri audio=image("audio");
		assertTrue(fragment.media.addMediaAttachment(audio, null));
		assertEquals(List.of(audio), LocalUploads.started);
		assertTrue(LocalImageChecks.pending.containsKey(first));
		LocalImageChecks.postResult(first, .9f, true);
		ShadowLooper.idleMainLooper();
		assertEquals(List.of(audio), LocalUploads.started);
		assertEquals(1, fragment.media.getMediaAttachmentsCount());
	}

	@Test public void resultForManuallyRemovedImageDoesNotRemoveTheRemainingThumbnail(){
		add(first);
		add(second);
		View toKeep=attachments().getChildAt(1);
		assertTrue(attachments().getChildAt(0).findViewById(R.id.delete).performClick());
		assertTrue(LocalUploads.started.isEmpty());

		LocalImageChecks.postResult(first, .9f, true);
		ShadowLooper.idleMainLooper();
		assertEquals(1, attachments().getChildCount());
		assertSame(toKeep, attachments().getChildAt(0));
		assertEquals(0, ShadowToast.shownToastCount());
		assertTrue(LocalUploads.started.isEmpty());
	}

	private void add(Uri uri){
		assertTrue(fragment.media.addMediaAttachment(uri, null));
		assertTrue(LocalImageChecks.pending.containsKey(uri));
	}

	private ReorderableLinearLayout attachments(){ return fragment.getView().findViewById(R.id.attachments); }

	private void detach(){
		host.get().getFragmentManager().beginTransaction().detach(fragment).commit();
		host.get().getFragmentManager().executePendingTransactions();
		assertTrue(fragment.isDetached());
		assertNull(fragment.getView());
	}

	private void assertBadgeText(View thumbnail, int res){
		TextView badge=thumbnail.findViewById(R.id.nsfw_badge);
		assertEquals(View.VISIBLE, badge.getVisibility());
		assertEquals(badge.getResources().getString(res), badge.getText().toString());
	}

	private static Uri image(String name){ return Uri.parse("content://"+AUTHORITY+"/"+name); }
}
