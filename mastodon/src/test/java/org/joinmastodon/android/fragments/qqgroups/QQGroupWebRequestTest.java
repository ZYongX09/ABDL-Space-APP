package org.joinmastodon.android.fragments.qqgroups;

import android.net.Uri;
import org.joinmastodon.android.CompatibilityTestApplication;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk={26,28},manifest=Config.NONE,application=CompatibilityTestApplication.class)
public class QQGroupWebRequestTest{
	private static final String INVITE="https://qun.qq.com/universal-share/share?tempid=h5_group_info";

	@Test public void onlyGetOnCurrentInviteCanLoadInTopFrame(){
		Uri invite=Uri.parse(INVITE);
		assertTrue(QQGroupDetailFragment.allowsWebRequest(INVITE,invite,"GET",true));
		assertFalse(QQGroupDetailFragment.allowsWebRequest(INVITE,invite,"POST",true));
		assertFalse(QQGroupDetailFragment.allowsWebRequest(INVITE,Uri.parse(INVITE+"&other=1"),"GET",true));
		assertFalse(QQGroupDetailFragment.allowsWebRequest(null,invite,"GET",true));
	}

	@Test public void knownHttpsAssetsOnlyUseReadMethodsWhileInviteIsCurrent(){
		Uri asset=Uri.parse("https://static-res.qq.com/fixture.png");
		assertTrue(QQGroupDetailFragment.allowsWebRequest(INVITE,asset,"GET",false));
		assertTrue(QQGroupDetailFragment.allowsWebRequest(INVITE,asset,"HEAD",false));
		assertFalse(QQGroupDetailFragment.allowsWebRequest(INVITE,asset,"POST",false));
		assertFalse(QQGroupDetailFragment.allowsWebRequest(INVITE,asset,"GET",true));
		assertFalse(QQGroupDetailFragment.allowsWebRequest(INVITE,Uri.parse("https://example.test/fixture.png"),"GET",false));
		assertFalse(QQGroupDetailFragment.allowsWebRequest(null,asset,"GET",false));
	}
}
