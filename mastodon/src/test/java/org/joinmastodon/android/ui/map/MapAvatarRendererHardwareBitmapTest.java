package org.joinmastodon.android.ui.map;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.BitmapDrawable;

import org.joinmastodon.android.CompatibilityTestApplication;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * The device crash (Software rendering doesn't support hardware bitmaps) requires a real
 * Bitmap.Config.HARDWARE bitmap, which Robolectric cannot allocate. These tests cover the
 * renderer's software-copy contract; the true hardware path stays verified by device logs
 * and on-device acceptance.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk={33,35}, application=CompatibilityTestApplication.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class MapAvatarRendererHardwareBitmapTest{
	@Test public void softwareConfigIsNotCopiedAndDrawsDirectly(){
		Context context=RuntimeEnvironment.getApplication();
		MapAvatarRenderer renderer=new MapAvatarRenderer(context);
		Bitmap image=Bitmap.createBitmap(8,8,Bitmap.Config.ARGB_8888); image.eraseColor(0xffaa3344);
		assertFalse(renderer.requiresSoftwareCopy(image));
		Bitmap rendered=renderer.draw(new BitmapDrawable(context.getResources(),image),"A");
		try{
			assertEquals(0xffaa3344,rendered.getPixel(rendered.getWidth()/2,rendered.getHeight()/2));
			assertFalse(image.isRecycled());
		}finally{ rendered.recycle(); image.recycle(); renderer.clear(); }
	}

	@Test public void nullDrawableFallsBackToInitialGlyph(){
		Context context=RuntimeEnvironment.getApplication();
		MapAvatarRenderer renderer=new MapAvatarRenderer(context);
		Bitmap rendered=renderer.draw(null,"?");
		try{
			assertEquals(Bitmap.Config.ARGB_8888,rendered.getConfig());
			assertEquals(48,Math.min(rendered.getWidth(),rendered.getHeight()));
			assertEquals(0xff6657cd,rendered.getPixel(10,10));
			assertEquals(0xffffffff,rendered.getPixel(8,8));
			assertEquals(0,rendered.getPixel(6,6));
			assertEquals(0,rendered.getPixel(1,1));
		}finally{ rendered.recycle(); renderer.clear(); }
	}

	@Test public void borderAndPhotoKeepTheirCircularMaskAndRestoreSourceBounds(){
		Context context=RuntimeEnvironment.getApplication();
		MapAvatarRenderer renderer=new MapAvatarRenderer(context);
		var avatar=new android.graphics.drawable.ColorDrawable(0xff229966);
		avatar.setBounds(4,5,16,17);
		Bitmap result=renderer.draw(avatar,"A");
		try{
			assertEquals(new android.graphics.Rect(4,5,16,17),avatar.getBounds());
			int center=result.getWidth()/2;
			assertEquals(0xffffffff,result.getPixel(2,center));
			assertEquals(0xff229966,result.getPixel(center,center));
			assertEquals(0,result.getPixel(1,1));
			assertEquals(0xff229966,result.getPixel(10,10));
			assertEquals(0xffffffff,result.getPixel(8,8));
			assertEquals(0,result.getPixel(6,6));
		}finally{ result.recycle(); renderer.clear(); }
	}

	@Test public void hardwareDetectionContractMatchesDeviceCrashCondition(){
		Context context=RuntimeEnvironment.getApplication();
		MapAvatarRenderer renderer=new MapAvatarRenderer(context);
		Bitmap software=Bitmap.createBitmap(4,4,Bitmap.Config.ARGB_8888);
		try{
			// The device crash happens exactly when getConfig()==HARDWARE on a software canvas.
			// Robolectric cannot allocate HARDWARE, so assert the gate's negative case here and
			// rely on device logs for the positive case.
			assertFalse(renderer.requiresSoftwareCopy(software));
		}finally{ software.recycle(); renderer.clear(); }
	}
}
