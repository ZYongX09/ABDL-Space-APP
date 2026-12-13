package org.joinmastodon.android.friendcards;

import android.content.Intent;
import android.provider.MediaStore;

import org.joinmastodon.android.CompatibilityTestApplication;
import org.joinmastodon.android.fragments.friendcards.FriendCardCreateFragment;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(manifest=Config.NONE, application=CompatibilityTestApplication.class)
public class FriendCardCoverPickerTest{
    @Test @Config(sdk={26, 28}) public void oldAndroidUsesImageGalleryInsteadOfDocuments(){
        Intent intent=FriendCardCreateFragment.coverPickerIntent(RuntimeEnvironment.getApplication());
        assertEquals(Intent.ACTION_PICK,intent.getAction());
        assertEquals(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,intent.getData());
        assertEquals("image/*",intent.getType());
        assertNotEquals(0,intent.getFlags() & Intent.FLAG_GRANT_READ_URI_PERMISSION);
        assertFalse(intent.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE,false));
    }

    @Test @Config(sdk=28) public void legacyGalleryCanReturnOnePhotoWithoutOpenableCategory(){
        Intent intent=FriendCardCreateFragment.coverPickerIntent(RuntimeEnvironment.getApplication());
        assertFalse(intent.hasCategory(Intent.CATEGORY_OPENABLE));
    }

    @Test @Config(sdk=33) public void modernAndroidUsesSingleImagePhotoPicker(){
        Intent intent=FriendCardCreateFragment.coverPickerIntent(RuntimeEnvironment.getApplication());
        assertEquals(MediaStore.ACTION_PICK_IMAGES,intent.getAction());
        assertEquals("image/*",intent.getType());
        assertFalse(intent.hasExtra(MediaStore.EXTRA_PICK_IMAGES_MAX));
    }
}
