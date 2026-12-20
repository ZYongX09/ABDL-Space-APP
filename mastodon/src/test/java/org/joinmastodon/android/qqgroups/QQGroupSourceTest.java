package org.joinmastodon.android.qqgroups;

import static org.junit.Assert.*;

import org.joinmastodon.android.CompatibilityTestApplication;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.IOException;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import javax.net.ssl.SSLHandshakeException;

import okhttp3.Call;
import okhttp3.Interceptor;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okio.Buffer;

@RunWith(RobolectricTestRunner.class)
@Config(sdk={26,28}, application=CompatibilityTestApplication.class)
public class QQGroupSourceTest{
	private static final String NUMBER="123456789";
	private static final String AUTH="SYNTHETIC_AUTH_VALUE";
	private static final String SHARE="https://qun.qq.com/universal-share/share?ac=1&authKey="+AUTH
			+"&busi_data=ZXlKbmNtOTFjRU5vWlc1a0lqb2lNVEl6TkRVMk56ZzVJbjA9&data=SYNTHETIC_DATA_123&svctype=4&tempid=h5_group_info";
	private static final String BLOCKED="<div class=\"q-blank-page\"><div class=\"q-blank-page__title\">该群聊已被封禁</div></div>";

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

	@Test public void emptyQuerySegmentsPreserveOriginalInviteButNeverReplaceRequiredValues(){
		for(String link:List.of(SHARE+"&",SHARE.replace("&data=","&&data="),SHARE.replace("?","?&"))){
			assertTrue(QQGroupSource.validShareUrl(link));
			assertEquals(List.of(link),QQGroupSource.extractLinks(link));
			assertEquals(QQGroupSource.qqJoinUriForShare(SHARE,NUMBER),QQGroupSource.qqJoinUriForShare(link,NUMBER));
		}
		for(String invalid:List.of(SHARE+"&&data=another",SHARE+"&&unknown",SHARE+"&=",SHARE+"&&=value",
				SHARE.replace("&data=SYNTHETIC_DATA_123","&&data="),SHARE.replace("&data=SYNTHETIC_DATA_123","&&")))
			assertFalse(QQGroupSource.validShareUrl(invalid));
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

	@Test public void transientFailureRetriesOnceAndReturnsStructuredMetadata() throws Exception{
		String body=page("","首屏",NUMBER,"12 人","合成简介","");
		List<String> requested=new ArrayList<>();
		var calls=fixtureCalls(chain->{
			requested.add(chain.request().url().toString());
			return requested.size()==1 ? response(chain.request(),503,"暂时不可用").header("Retry-After","1").build()
					: response(chain.request(),200,body).build();
		});
		List<Call> pending=new ArrayList<>();
		List<Long> delays=new ArrayList<>();
		QQGroupSource.Page result=QQGroupSource.readDetailPage(SHARE,pending::add,()->false,
				delay->{ delays.add(delay); return true; },calls);
		assertEquals(List.of(SHARE,SHARE),requested);
		assertEquals(2,pending.size());
		assertEquals(List.of(1000L),delays);
		assertEquals(SHARE,result.finalUrl);
		assertEquals(QQGroupSource.State.AVAILABLE,result.observation.state);
		assertEquals(NUMBER,result.observation.groupNumber);
		assertEquals("首屏",result.observation.name);
		assertEquals(Integer.valueOf(12),result.observation.memberCount);
		assertEquals("合成简介",result.observation.description);
	}

	@Test public void persistentFailureAndRateLimitDoNotLoop() throws Exception{
		List<String> requested=new ArrayList<>();
		for(int status:new int[]{503,429}){
			requested.clear();
			var calls=fixtureCalls(chain->{
				requested.add(chain.request().url().toString());
				return response(chain.request(),status,"").header("Retry-After",status==429 ? "40" : "0").build();
			});
			assertThrows(QQGroupSource.TemporaryFailure.class,()->QQGroupSource.readDetailPage(SHARE,call->{},()->false,delay->true,calls));
			assertEquals(status==429 ? 1 : 2,requested.size());
		}
		assertEquals(-1,QQGroupSource.retryDelayMillis(429,null,0));
		assertEquals(-1,QQGroupSource.retryDelayMillis(401,"0",0));
		assertEquals(-1,QQGroupSource.retryDelayMillis(503,"invalid",0));
		assertEquals(1000,QQGroupSource.retryDelayMillis(503,"Thu, 1 Jan 1970 00:00:01 GMT",0));
		assertTrue(QQGroupSource.retryableTransport(new SocketTimeoutException()));
		assertFalse(QQGroupSource.retryableTransport(new SSLHandshakeException("fixture")));
	}

	@Test public void resolvesOnlyTheOfficialShortLinkAndStopsBeforeAnyLateOrInvalidHop() throws Exception{
		String shortLink="https://qm.qq.com/q/Synthetic_01";
		List<String> requested=new ArrayList<>();
		AtomicBoolean cancelled=new AtomicBoolean();
		for(String target:List.of(SHARE,"https://example.invalid/universal-share/share")){
			for(boolean cancelAtRedirect:new boolean[]{false,true}){
				requested.clear();
				cancelled.set(false);
				var calls=fixtureCalls(chain->{
					String url=chain.request().url().toString();
					requested.add(url);
					if(shortLink.equals(url)){
						cancelled.set(cancelAtRedirect);
						return response(chain.request(),302,"").header("Location",target).build();
					}
					return response(chain.request(),200,page("","群",NUMBER,"10 人","","")).build();
				});
				if(!cancelAtRedirect && SHARE.equals(target)){
					var fetched=QQGroupSource.readDetailPage(shortLink,call->{},cancelled::get,delay->false,calls);
					assertEquals(SHARE,fetched.finalUrl);
					assertEquals(NUMBER,fetched.observation.groupNumber);
					assertEquals(List.of(shortLink,SHARE),requested);
				}else{
					assertThrows(IOException.class,()->QQGroupSource.readDetailPage(shortLink,call->{},cancelled::get,delay->false,calls));
					assertEquals(List.of(shortLink),requested);
				}
			}
		}

		String otherShare=SHARE.replace(AUTH,"OTHER_SYNTHETIC_AUTH");
		requested.clear();
		var secondRedirect=fixtureCalls(chain->{
			String url=chain.request().url().toString();
			requested.add(url);
			return response(chain.request(),302,"").header("Location",shortLink.equals(url) ? SHARE : otherShare).build();
		});
		assertThrows(IOException.class,()->QQGroupSource.readDetailPage(shortLink,call->{},()->false,delay->false,secondRedirect));
		assertEquals(List.of(shortLink,SHARE),requested);
	}

	@Test public void cancellationDuringRetryWaitPreventsAnotherCall(){
		AtomicBoolean cancelled=new AtomicBoolean();
		List<Call> pending=new ArrayList<>();
		var calls=fixtureCalls(chain->response(chain.request(),503,"").build());
		assertThrows(IOException.class,()->QQGroupSource.readDetailPage(SHARE,pending::add,cancelled::get,delay->{
			cancelled.set(true);
			return true;
		},calls));
		assertTrue(cancelled.get());
		assertEquals(1,pending.size());
	}

	@Test public void tlsFailuresAreNotRetried(){
		List<Call> pending=new ArrayList<>();
		var calls=fixtureCalls(chain->{ throw new SSLHandshakeException("fixture"); });
		assertThrows(IOException.class,()->QQGroupSource.readDetailPage(SHARE,pending::add,()->false,delay->{
			throw new AssertionError("TLS failures must not retry");
		},calls));
		assertEquals(1,pending.size());
	}

	@Test public void limitsResponseBytesEvenWithoutContentLength() throws Exception{
		int limit=512*1024;
		MediaType html=MediaType.get("text/html; charset=utf-8");
		String markup=page("","群",NUMBER,"10 人","","");
		String exact=markup+" ".repeat(limit-markup.getBytes(StandardCharsets.UTF_8).length);
		var atLimit=fixtureCalls(chain->response(chain.request(),200,exact).build());
		assertEquals(NUMBER,QQGroupSource.readDetailPage(SHARE,call->{},()->false,delay->false,atLimit).observation.groupNumber);

		String oversized=exact+" "; // More bytes than allowed, but fewer Java characters.
		for(boolean declared:new boolean[]{true,false}){
			var calls=fixtureCalls(chain->response(chain.request(),200,"").body(declared
					? ResponseBody.create(html,oversized) : ResponseBody.create(html,-1L,new Buffer().writeUtf8(oversized))).build());
			assertThrows(IOException.class,()->QQGroupSource.readDetailPage(SHARE,call->{},()->false,delay->{
				throw new AssertionError("Oversized responses must not retry");
			},calls));
		}
	}

	private static Function<String,Call> fixtureCalls(Interceptor fixture){
		OkHttpClient client=new OkHttpClient.Builder().addInterceptor(fixture).dns(host->{
			throw new AssertionError("Transport fixtures must not resolve network hosts");
		}).build();
		return url->client.newCall(new Request.Builder().url(url).build());
	}

	private static Response.Builder response(Request request,int status,String body){
		return new Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(status).message("fixture")
				.body(ResponseBody.create(MediaType.get("text/html; charset=utf-8"),body));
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

	@Test public void acceptsOnlyWellGroupedExactMemberCounts(){
		for(String grouped:List.of("１,２３４ 人"," １，２３４ 群成员 ","１ ２３４ 人","1&nbsp;234 成员","1\u202f234 人","１&#8239;２３４ 人")){
			assertEquals(grouped,Integer.valueOf(1234),availableWithMembers(grouped).memberCount);
		}
		assertEquals(Integer.valueOf(0),availableWithMembers("0 人").memberCount);
		assertEquals(Integer.valueOf(0),availableWithMembers(" ０ 群成员\u3000").memberCount);
		assertEquals(Integer.valueOf(1_000_000),availableWithMembers("1000000").memberCount);
		assertEquals(Integer.valueOf(1_000_000),availableWithMembers("1,000,000 人").memberCount);
	}

	@Test public void unknownMemberCountsDoNotAffectAvailableIdentity(){
		for(String members:List.of(""," 群成员 ","-1 人","1000001 人","1,000,001 人","10000000 人","00,001,000 人",
				"1 2 8 人","12,34 人","1  234 人","1\t234 人","1,,234 人","1,000，000 人","１,０００\u202f０００ 人",
				"128/200 人","当前 128 人 / 上限 200 人","合计 128 人","128–200 人","约128人","128+ 人","1.2万")){
			assertNull(members,availableWithMembers(members).memberCount);
		}
	}

	@Test public void missingDuplicateAndDistributedCountsStayUnknown(){
		String group="123456"; // A valid group number that would also fit the count range.
		String memberNode="<span class=\"member-count\">128 人</span>";
		String html=page("","测试群",group,"128 人","简介文字","");
		String noCount=html.replace(memberNode,"");
		String distribution="<div class=\"detail-info member-distribution\">"+memberNode+"</div>";
		for(String untrusted:List.of(noCount,
				html.replace(memberNode,memberNode+"<span class=\"member-count\"></span>"),
				page(distribution,"测试群",group,"","简介文字","").replace("<span class=\"member-count\"></span>",""),
				noCount.replace("<div class=\"detail-info\">",memberNode+"<div class=\"detail-info\">"),
				html.replace("class=\"member-count\"","class=\"member-distribution\""))){
			var observation=QQGroupSource.parseHtml(untrusted);
			assertEquals(QQGroupSource.State.AVAILABLE,observation.state);
			assertEquals(group,observation.groupNumber);
			assertNull(observation.memberCount);
		}
	}

	@Test public void neverCombinesFieldsFromSeparateCards(){
		String avatar="https://p.qlogo.cn/gh/"+NUMBER+"/640/";
		String splitNumber="<div class=\"group-base-info\"><div class=\"detail-info\"><span class=\"normal-code\">群号: "+NUMBER+"</span></div></div>";
		String original=page("","测试群",NUMBER,"128 人","简介文字",avatar);
		var splitIdentity=QQGroupSource.parseHtml(original.replace("<span class=\"normal-code\">群号: "+NUMBER+"</span>","")
				.replace("<div class=\"group-base-info\">",splitNumber+"<div class=\"group-base-info\">"));
		assertEquals(QQGroupSource.State.UNAVAILABLE,splitIdentity.state);
		assertNull(splitIdentity.groupNumber);

		String secondCard="<div class=\"group-base-info\"><div class=\"detail-info\"><span class=\"member-count\">999 人</span></div>"
				+"<div class=\"group-description__content\">其他卡简介</div><div class=\"avatar-wrapper\"><img class=\"avatar\" src=\""+avatar+"\"></div></div>";
		String onlyIdentity=page(secondCard,"测试群",NUMBER,"","","")
				.replace("<span class=\"member-count\"></span>","")
				.replace("<div class=\"group-description\"><div class=\"group-description__content\"><span></span></div></div>","")
				.replace("<div class=\"avatar-wrapper\"><img class=\"avatar\" src=\"\"></div>","");
		var matched=assertMemberCountUnknown(onlyIdentity);
		assertNull(matched.description);
		assertNull(matched.avatarUrl);

		// Even when the identity card has a count, another candidate card makes the count ambiguous.
		assertMemberCountUnknown(page("<div class=\"group-base-info\"></div>","测试群",NUMBER,"128 人","",avatar));
	}

	private static QQGroupSource.Observation availableWithMembers(String members){
		return assertAvailableIdentity(page("","测试群",NUMBER,members,"简介文字",""));
	}

	private static QQGroupSource.Observation assertMemberCountUnknown(String html){
		var observation=assertAvailableIdentity(html);
		assertNull(observation.memberCount);
		return observation;
	}

	private static QQGroupSource.Observation assertAvailableIdentity(String html){
		var observation=QQGroupSource.parseHtml(html);
		assertEquals(QQGroupSource.State.AVAILABLE,observation.state);
		assertEquals("测试群",observation.name);
		assertEquals(NUMBER,observation.groupNumber);
		return observation;
	}

	@Test public void genericUnavailablePageIsNeverABlockAndNeedsNoNumber(){
		var observation=QQGroupSource.parseHtml("<html><body><div id=\"__nuxt\"><div class=\"q-blank-page\"><div class=\"q-blank-page__title\">内容暂无法展示</div></div></div></body></html>");
		assertEquals(QQGroupSource.State.UNAVAILABLE,observation.state);
		assertNull(observation.groupNumber);
	}

	@Test public void explicitBlockRequiresUniqueRenderedGroupNumber(){
		String html=page(BLOCKED,"",NUMBER,"128 人","简介文字","");
		var bound=QQGroupSource.parseHtml(html);
		assertEquals(QQGroupSource.State.SUSPECTED,bound.state);
		assertEquals(NUMBER,bound.groupNumber);
		assertNull(bound.memberCount);
		assertNull(bound.description);
		var withSecondCard=QQGroupSource.parseHtml(page(BLOCKED+"<div class=\"group-base-info\"></div>","",NUMBER,"","",""));
		assertEquals(QQGroupSource.State.SUSPECTED,withSecondCard.state);
		assertEquals(NUMBER,withSecondCard.groupNumber);

		String numberNode="<span class=\"normal-code\">群号: "+NUMBER+"</span>";
		for(String untrusted:List.of(page(BLOCKED,"","","","",""),
				html.replace(numberNode,numberNode+numberNode),
				html.replace("该群聊已被封禁","该群聊已被封禁，请重试"),
				html.replace(BLOCKED,BLOCKED+BLOCKED))){
			var unbound=QQGroupSource.parseHtml(untrusted);
			assertEquals(QQGroupSource.State.UNAVAILABLE,unbound.state);
			assertNull(unbound.groupNumber);
			assertNull(unbound.memberCount);
		}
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
