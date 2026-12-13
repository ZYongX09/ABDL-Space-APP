package org.joinmastodon.android.fragments;

import static org.junit.Assert.*;

import android.Manifest;
import android.app.Activity;
import android.app.Application;
import android.app.DialogFragment;
import android.content.ClipData;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageButton;

import org.joinmastodon.android.model.Instance;
import org.joinmastodon.android.model.InstanceV1;
import org.joinmastodon.android.ui.media.MediaPickerConfig;
import org.joinmastodon.android.ui.media.MediaStoreLoader;
import org.joinmastodon.android.ui.viewcontrollers.ComposeMediaViewController;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;
import org.robolectric.shadow.api.Shadow;
import org.robolectric.shadows.ShadowActivity;
import org.robolectric.shadows.ShadowApplication;
import org.robolectric.util.ReflectionHelpers;
import org.robolectric.util.ReflectionHelpers.ClassParameter;

import java.util.Arrays;
import java.util.List;

@RunWith(RobolectricTestRunner.class)
@Config(sdk={26, 28, 29, 35}, application=Application.class, qualifiers="en")
@LooperMode(LooperMode.Mode.PAUSED)
public class ComposeMediaPickerCompatibilityTest{
	private ActivityController<Activity> host;
	private PickerFragment composer;
	private ShadowActivity activity;

	/** Keep the native fragment/permission/result lifecycle; skip the editor's account bootstrap. */
	public static class PickerFragment extends ComposeFragment{
		@Override public void onCreate(Bundle state){
			Shadow.directlyOn(this, DialogFragment.class, "onCreate", ClassParameter.from(Bundle.class, state));
			instance=new InstanceV1();
		}
		@Override public View onCreateView(LayoutInflater inflater, ViewGroup container, Bundle state){
			ImageButton button=new ImageButton(getActivity());
			bindMediaButton(button);
			return button;
		}
		@Override public void onViewCreated(View view, Bundle state){}
		@Override protected void onShown(){}
	}

	@Before public void setUp(){
		ShadowApplication app=Shadow.extract(RuntimeEnvironment.getApplication());
		app.denyPermissions(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.READ_MEDIA_IMAGES,
				Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED, Manifest.permission.CAMERA);
		host=Robolectric.buildActivity(Activity.class).setup();
		Activity realActivity=host.get();
		composer=new PickerFragment();
		realActivity.getFragmentManager().beginTransaction().add(android.R.id.content, composer).commit();
		realActivity.getFragmentManager().executePendingTransactions();
		activity=Shadow.extract(realActivity);
	}

	@After public void tearDown(){
		if(host!=null)
			host.close();
	}

	@Test public void longPressBrowsesWithoutStoragePermissionAndKeepsServerMimeTypes(){
		composer.instance.configuration=new Instance.Configuration();
		composer.instance.configuration.mediaAttachments=new Instance.MediaAttachmentsConfiguration();
		composer.instance.configuration.mediaAttachments.supportedMimeTypes=List.of("image/png", "audio/mpeg");

		assertTrue(composer.getView().performLongClick());

		assertArrayEquals(new String[]{"image/png", "audio/mpeg"}, filePicker().intent.getStringArrayExtra(Intent.EXTRA_MIME_TYPES));
		assertFalse(new MediaStoreLoader(composer.getActivity()).hasPermission(new MediaPickerConfig()));
	}

	@Test public void denyingMediaLibraryAccessFallsBackToFileBrowsing(){
		assertTrue(composer.getView().performClick());
		ShadowActivity.IntentForResult prompt=activity.getNextStartedActivityForResult();
		assertNotNull(prompt);
		assertEquals("android.content.pm.action.REQUEST_PERMISSIONS", prompt.intent.getAction());
		String[] permissions=prompt.intent.getStringArrayExtra("android.content.pm.extra.REQUEST_PERMISSIONS_NAMES");
		assertTrue(Arrays.asList(permissions).contains(Build.VERSION.SDK_INT>=33
				? Manifest.permission.READ_MEDIA_IMAGES : Manifest.permission.READ_EXTERNAL_STORAGE));
		int[] denied=new int[permissions.length];
		Arrays.fill(denied, PackageManager.PERMISSION_DENIED);
		activity.receiveResult(prompt.intent, Activity.RESULT_OK, new Intent()
				.putExtra("android.content.pm.extra.REQUEST_PERMISSIONS_NAMES", permissions)
				.putExtra("android.content.pm.extra.REQUEST_PERMISSIONS_RESULTS", denied));

		assertArrayEquals(new String[]{"image/*", "video/*"}, filePicker().intent.getStringArrayExtra(Intent.EXTRA_MIME_TYPES));
	}

	@Test public void canceledOrEmptyPickerResultsLeaveTheDraftUnchanged(){
		assertEmptyResult(Activity.RESULT_CANCELED, null);
		assertEmptyResult(Activity.RESULT_OK, null);
		assertEmptyResult(Activity.RESULT_OK, new Intent());
		Intent textOnly=new Intent();
		textOnly.setClipData(ClipData.newPlainText("not a file", "text"));
		assertEmptyResult(Activity.RESULT_OK, textOnly);
	}

	private void assertEmptyResult(int resultCode, Intent result){
		assertTrue(composer.getView().performLongClick());
		activity.receiveResult(filePicker().intent, resultCode, result);
		ComposeMediaViewController media=ReflectionHelpers.getField(composer, "mediaViewController");
		assertTrue(media.isEmpty());
	}

	private ShadowActivity.IntentForResult filePicker(){
		ShadowActivity.IntentForResult request=activity.getNextStartedActivityForResult();
		assertNotNull(request);
		assertEquals(Intent.ACTION_GET_CONTENT, request.intent.getAction());
		assertTrue(request.intent.hasCategory(Intent.CATEGORY_OPENABLE));
		assertEquals("*/*", request.intent.getType());
		assertTrue(request.intent.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE, false));
		return request;
	}
}
