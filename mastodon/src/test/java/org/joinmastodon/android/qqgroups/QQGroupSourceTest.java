package org.joinmastodon.android.qqgroups;

import static org.junit.Assert.*;

import org.joinmastodon.android.CompatibilityTestApplication;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.List;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=28, application=CompatibilityTestApplication.class)
public class QQGroupSourceTest{
	private static final String NUMBER="123456789";
	private static final String AUTH="SYNTHETIC_AUTH_VALUE";
	private static final String SHARE="https://qun.qq.com/universal-share/share?ac=1&authKey="+AUTH
			+"&busi_data=ZXlKbmNtOTFjRU5vWlc1a0lqb2lNVEl6TkRVMk56ZzVJbjA9&data=SYNTHETIC_DATA_123&svctype=4&tempid=h5_group_info";

	private static String page(String extra,String name,String number,String members,String description,String avatar){
		return "<!doctype html><html><body><div id=\"__nuxt\"><div class=\"group-v2 group-v2--mobile\">"
				+"<div class=\"q-navbar-direction group-v2__nav-bar\"><div class=\"q-navbar-direction__left\"><img class=\"q-navbar-direction__left-logo\"></div>"
				+"<div class=\"q-navbar-direction__right\"><button class=\"q-button\">打开QQ</button></div></div>"
				+extra
				+"<div class=\"group-base-info\"><div class=\"avatar-text-area\"><div class=\"avatar-wrapper\"><img class=\"avatar\" src=\""+avatar+"\"></div>"
				+"<div class=\"text-info\"><div class=\"name-row\"><div class=\"group-name\">"+name+"</div></div>"
				+"<div class=\"detail-info\"><span class=\"member-count\">"+members+"</span><span class=\"normal-code\">群号: "+number+"</span></div></div></div>"
				+"<div class=\"group-description\"><div class=\"group-description__content\"><span>"+description+"</span></div></div></div>"
				+"</div></div></body></html>";
	}

	@Test public void acceptsOnlyExactSignedGroupShareShapes(){
		assertTrue(QQGroupSource.validShareUrl(SHARE));
		assertTrue(QQGroupSource.validShareUrl(SHARE.replace(AUTH,"A%2Bb%2Fc")));
		assertTrue(QQGroupSource.validShareUrl("https://qm.qq.com/q/Synthetic_01"));
		for(String invalid:List.of(
				SHARE.replace("https://","http://"),
				SHARE.replace("qun.qq.com","example.test"),
				SHARE.replace("/universal-share/share","/other"),
				SHARE.replace("&tempid=h5_group_info",""),
				SHARE.replace("&data=SYNTHETIC_DATA_123",""),
				SHARE+"&data=duplicate",
				SHARE+"#fragment",
				SHARE.replace("SYNTHETIC_AUTH_VALUE","bad value"),
				"https://qm.qq.com/q/x?redirect=1",
				"https://qm.qq.com/other/Synthetic_01")){
			assertFalse(invalid,QQGroupSource.validShareUrl(invalid));
		}
	}

	@Test public void extractsOnlyValidLinksFromPastedText(){
		assertEquals(List.of(SHARE),QQGroupSource.extractLinks("分享给你，点击加入："+SHARE+"。"));
		assertEquals(List.of(SHARE),QQGroupSource.extractLinks(SHARE+" "+SHARE));
		assertTrue(QQGroupSource.extractLinks("https://example.test/universal-share/share?tempid=h5_group_info").isEmpty());
		assertTrue(QQGroupSource.extractLinks("https://qun.qq.com/universal-share/share?tempid=h5_group_info").isEmpty());
	}

	@Test public void preservesSignedBytesAcrossUnicodeShareTextSeparators(){
		String encoded=SHARE.replace(AUTH,"A%2Bb%2Fc");
		for(String separator:List.of("\t","\n","\u0085","\u00a0","\u2009","\u2028","\u202f","\u3000")){
			assertEquals(List.of(encoded), QQGroupSource.extractLinks("加入群聊："+encoded+separator+"点击查看"));
		}
		String shortInvite="https://qm.qq.com/q/Synthetic_01";
		assertEquals(List.of(encoded,shortInvite), QQGroupSource.extractLinks(encoded+"\u3000"+shortInvite));
	}

	@Test public void parsesAvailableMetadataAndValidatesGroupAvatar(){
		var observation=QQGroupSource.parseHtml(page("", "测试群", NUMBER, "128 人", "简介文字", "https://p.qlogo.cn/gh/"+NUMBER+"/640/"));
		assertEquals(QQGroupSource.State.AVAILABLE,observation.state);
		assertEquals("测试群",observation.name);
		assertEquals(NUMBER,observation.groupNumber);
		assertEquals(Integer.valueOf(128),observation.memberCount);
		assertEquals("简介文字",observation.description);
		assertEquals("https://p.qlogo.cn/gh/"+NUMBER+"/640/",observation.avatarUrl);
		assertTrue(QQGroupSource.validAvatarUrl(observation.avatarUrl));
		assertTrue(QQGroupSource.isAvatarFor(observation.avatarUrl,NUMBER));
		assertFalse(QQGroupSource.isAvatarFor(observation.avatarUrl,"987654321"));
		assertFalse(QQGroupSource.validAvatarUrl("https://qh.qlogo.cn/g?b=qq&ek=SYNTHETIC"));
		assertFalse(QQGroupSource.validAvatarUrl("https://p.qlogo.cn/gh/"+NUMBER+"/640/?redirect=1"));
	}

	@Test public void genericUnavailablePageIsNeverABlockAndNeedsNoNumber(){
		var observation=QQGroupSource.parseHtml("<html><body><div id=\"__nuxt\"><div class=\"q-blank-page\"><div class=\"q-blank-page__title\">内容暂无法展示</div></div></div></body></html>");
		assertEquals(QQGroupSource.State.UNAVAILABLE,observation.state);
		assertNull(observation.groupNumber);
	}

	@Test public void explicitBlockRequiresMatchingRenderedGroupNumber(){
		String blocked="<div class=\"q-blank-page\"><div class=\"q-blank-page__title\">该群聊已被封禁</div></div>";
		var bound=QQGroupSource.parseHtml(page(blocked, "", NUMBER, "", "", ""));
		assertEquals(QQGroupSource.State.SUSPECTED,bound.state);
		assertEquals(NUMBER,bound.groupNumber);
		var unbound=QQGroupSource.parseHtml(page(blocked, "", "", "", "", ""));
		assertEquals(QQGroupSource.State.UNAVAILABLE,unbound.state);
		assertNull(unbound.groupNumber);
	}

	@Test public void ignoresMetadataInsideScriptsAndOversizedBodies(){
		String spoofed="<html><body><script>document.write('<div class=\"group-name\">假群</div>')</script><div id=\"__nuxt\"></div></body></html>";
		assertEquals(QQGroupSource.State.UNAVAILABLE,QQGroupSource.parseHtml(spoofed).state);
		assertEquals(QQGroupSource.State.UNAVAILABLE,QQGroupSource.parseHtml("a".repeat(512*1024+1)).state);
	}

	@Test public void joinIntentMustMatchCurrentShareAndGroupNumber(){
		String proposal="mqqapi://card/show_pslcard?src_type=app&version=1&uin="+NUMBER
				+"&card_type=group&wSourceSubID=1028&authSig="+AUTH;
		var uri=QQGroupSource.qqJoinUri(proposal,SHARE,NUMBER);
		assertNotNull(uri);
		assertEquals("mqqapi",uri.getScheme());
		assertEquals(NUMBER,uri.getQueryParameter("uin"));
		assertEquals(AUTH,uri.getQueryParameter("authSig"));
		assertNull(QQGroupSource.qqJoinUri(proposal,SHARE,"987654321"));
		assertNull(QQGroupSource.qqJoinUri(proposal.replace(AUTH,"OTHER_AUTH"),SHARE,NUMBER));
		assertNull(QQGroupSource.qqJoinUri("mqqapi://forward/url?url="+AUTH,SHARE,NUMBER));
		assertNull(QQGroupSource.qqJoinUri(proposal+"&extra=1",SHARE,NUMBER));
	}

	@Test public void nativeLaunchUsesOnlyTheVerifiedShare(){
		var uri=QQGroupSource.qqJoinUriForShare(SHARE.replace(AUTH,"A%2BB%2FC"),NUMBER);
		assertNotNull(uri);
		assertEquals("A+B/C",uri.getQueryParameter("authSig"));
		assertEquals(NUMBER,uri.getQueryParameter("uin"));
		assertNull(QQGroupSource.qqJoinUriForShare("https://qm.qq.com/q/Synthetic_01",NUMBER));
		assertNull(QQGroupSource.qqJoinUriForShare(SHARE.replace("qun.qq.com","example.test"),NUMBER));
		assertNull(QQGroupSource.qqJoinUriForShare(SHARE,"0"));
	}
}
