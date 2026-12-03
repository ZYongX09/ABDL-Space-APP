package org.joinmastodon.android.ui.views;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.view.View;

import org.joinmastodon.android.CompatibilityTestApplication;
import org.joinmastodon.android.GlobalUserPreferences;
import org.joinmastodon.android.R;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.util.ReflectionHelpers;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=28,application=CompatibilityTestApplication.class,qualifiers="en-w320dp-h720dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class HomeTimelineSkeletonViewTest{
	@Test public void staticLoadingPaintsAvatarAndTextWithinTheViewport(){
		boolean reduceMotion=GlobalUserPreferences.reduceMotion;
		GlobalUserPreferences.reduceMotion=true;
		try(var controller=Robolectric.buildActivity(Activity.class)){
			Activity activity=controller.get();
			activity.setTheme(R.style.Theme_Mastodon_Light);
			controller.setup();
			HomeTimelineSkeletonView view=new HomeTimelineSkeletonView(activity,null);
			activity.setContentView(view);
			view.setContentInsets(48,24);
			view.setPresentation(true,true);
			view.layout(0,0,320,360);
			Bitmap image=Bitmap.createBitmap(320,360,Bitmap.Config.ARGB_8888);
			try{
				view.draw(new Canvas(image));
				assertEquals(0,image.getPixel(36,36));
				assertNotEquals(0,image.getPixel(36,82));
				assertNotEquals(0,image.getPixel(80,112));
				assertEquals(0,image.getPixel(36,354));
				assertEquals(activity.getString(R.string.loading),view.getContentDescription());
				assertFalse(view.isClickable());
				assertNull(ReflectionHelpers.getField(view,"animator"));
				view.setPresentation(false,true);
				assertEquals(View.GONE,view.getVisibility());
			}finally{ image.recycle(); }
		}finally{ GlobalUserPreferences.reduceMotion=reduceMotion; }
	}
}
