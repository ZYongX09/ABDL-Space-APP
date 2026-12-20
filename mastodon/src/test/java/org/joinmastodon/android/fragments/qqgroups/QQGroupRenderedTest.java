package org.joinmastodon.android.fragments.qqgroups;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import org.joinmastodon.android.CompatibilityTestApplication;
import org.joinmastodon.android.api.requests.qqgroups.QQGroupRequest;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.List;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk={26,28},application=CompatibilityTestApplication.class)
public class QQGroupRenderedTest{
	private static final String ID="76f30a81-1785-4e0d-b385-facdbbe7ca99", NUMBER="12345678";
	private static final String SHORT="https://qm.qq.com/q/SyntheticEntry";
	private static final String SHARE="https://qun.qq.com/universal-share/share?authKey=Fixture%2BKey&busi_data=FixtureBusi&data=FixtureData&tempid=h5_group_info";
	private static final String AVATAR="https://p.qlogo.cn/gh/"+NUMBER+"/640/";

	@Test public void rowIdentityMustMatchAndMissingCountIsNeverZero(){
		var value=page();
		value.addProperty("member_count",0);
		assertEquals(Integer.valueOf(0),parse(value).memberCount());
		value.addProperty("member_count","0");
		assertNull(parse(value).memberCount());
		value.addProperty("member_count",1000001);
		assertNull(parse(value).memberCount());
		value.remove("member_count");
		assertNull(parse(value).memberCount());
		value.addProperty("group_number","87654321");
		assertNull(parse(value));
	}

	@Test public void optionalValuesDoNotTurnAValidIdentityIntoAFailedReport(){
		var value=page();
		value.addProperty("member_count",24);
		value.addProperty("avatar_url",AVATAR);
		value.addProperty("cover_url","https://static-res.qq.com/fixture/cover.jpg");
		value.addProperty("level","LV6");
		value.addProperty("created_on","2024-02-29");
		var stats=new JsonArray();
		stats.add(stat("gender","50%","女生 共12人"));
		stats.add(stat("region","广东","共7人"));
		stats.add(stat("age","00后","共25人"));
		value.add("distribution",stats);
		var data=parse(value);
		assertEquals(List.of(new QQGroupRendered.Stat("gender","50%","女生 共12人"),new QQGroupRendered.Stat("region","广东","共7人")),data.distribution());
		assertEquals("2024-02-29",data.createdOn());
		assertEquals(AVATAR,data.observation().get("avatar_url").getAsString());
		assertNotNull(data.coverUrl());
		assertFalse(data.observation().has("cover_url"));
		value.addProperty("created_on","2026-02-29");
		value.addProperty("avatar_url",AVATAR.replace(NUMBER,"87654321"));
		value.addProperty("cover_url","https://static-res.qq.com/fixture/cover.jpg?token=nonpublic");
		value.addProperty("level","9999");
		data=parse(value);
		assertNull(data.createdOn());
		assertNull(data.avatarUrl());
		assertNull(data.coverUrl());
		assertNull(data.level());
	}

	@Test public void nativeMultilineDescriptionCanKeepPlainHostButObservationCannot(){
		var value=page();
		value.addProperty("description","第一行\n第二行 example.invalid/app\n第三行");
		var tags=new JsonArray();
		tags.add("synthetic label");
		tags.add("synthetic label a.invalid");
		tags.add("another.invalid");
		value.add("tags",tags);
		value.addProperty("qr_url","https://static-res.qq.com/fixture/qr.png");
		value.addProperty("observation_ticket","not-page-data");
		var data=parse(value);
		assertEquals("第一行\n第二行 example.invalid/app\n第三行",data.description());
		var body=data.observation();
		assertEquals("第一行\n第二行 \n第三行",body.get("description").getAsString());
		assertEquals(1,body.getAsJsonArray("tags").size());
		assertFalse(body.has("observation_ticket"));
		assertFalse(body.has("qr_url"));
		assertFalse(body.toString().contains("example.invalid"));
		value.addProperty("name","only-a-link.invalid");
		assertNull(parse(value).observation());
	}

	@Test public void anUnsafeOptionalFieldDoesNotPoisonTheObservation(){
		var value=page();
		for(String raw:List.of("Ａuthorization: synthetic", "https%3A%2F%2Fexample.invalid/path", "exa\u200bmple.invalid/path", "%3Cscript>")){
			value.addProperty("description",raw);
			assertTrue(raw,parse(value).observation().get("description").isJsonNull());
		}
	}

	@Test public void invitationMaterialAndEncodedMarkupAreNeverDisplayText(){
		var value=page();
		value.addProperty("description","before Fixture%2BKey Fixture+Key FixtureBusi FixtureData SyntheticEntry after");
		var data=parse(value);
		assertFalse(data.description().contains("Fixture"));
		assertFalse(data.observation().toString().contains("SyntheticEntry"));
		value.addProperty("description","&lt;script&gt;");
		assertNull(parse(value).description());
		value.addProperty("name","\u202eText");
		assertNull(parse(value));
	}

	@Test public void browserLocationNeverReplacesTheApprovedShare(){
		String path=SHARE.substring(0,SHARE.indexOf('?'));
		assertEquals(QQGroupPageLocation.Match.EXACT,QQGroupPageLocation.compare(SHARE,SHARE));
		for(String anchor:List.of("#","#/","#details","#/details","#group-v2"))
			assertEquals(QQGroupPageLocation.Match.ANCHOR_ONLY,QQGroupPageLocation.compare(SHARE,SHARE+anchor));
		for(String same:List.of(SHARE.replace("%2B","%2b"),SHARE+"&",SHARE.replace("&data=FixtureData&tempid=h5_group_info","&tempid=h5_group_info&data=FixtureData")))
			assertEquals(QQGroupPageLocation.Match.EQUIVALENT,QQGroupPageLocation.compare(SHARE,same));
		for(String cleaned:List.of(path,path+"?tempid=h5_group_info",SHARE.replace("&data=FixtureData","")))
			assertEquals(QQGroupPageLocation.Match.CLEANED,QQGroupPageLocation.compare(SHARE,cleaned));
		for(String changed:List.of(SHARE.replace("FixtureBusi","Other"),SHARE.replace("FixtureData","Other"),
				SHARE.replace("Fixture%2BKey","Other"),SHARE+"&data=FixtureData",SHARE+"&other=1",SHARE+"&data=",SHARE+"&=1"))
			assertEquals(QQGroupPageLocation.Match.OTHER_INVITE,QQGroupPageLocation.compare(SHARE,changed));
		for(String outside:List.of(SHORT,SHARE+"#/login",SHARE+"#captcha",SHARE+"#details?data=x",SHARE+"#//elsewhere",SHARE+"#"+"x".repeat(129),
				SHARE.replace("https:","http:"),SHARE.replace("qun.qq.com","example.invalid"),SHARE.replace("/share?","/other?"),SHARE.replace("%2B","%2")))
			assertEquals(QQGroupPageLocation.Match.OUTSIDE,QQGroupPageLocation.compare(SHARE,outside));
	}

	@Test public void navigationAndCompletionAreBoundedToThisVisit(){
		assertTrue(QQGroupPageReader.isDestination(SHARE,SHARE));
		assertTrue(QQGroupPageReader.isDestination(SHORT,SHARE));
		assertFalse(QQGroupPageReader.isDestination(SHARE,SHARE.replace("FixtureBusi","OtherFixture")));
		assertFalse(QQGroupPageReader.isDestination(SHORT,SHORT));
		assertFalse(QQGroupPageReader.isDestination(SHORT,SHARE+"#fragment"));
		assertFalse(QQGroupPageReader.canSettle(true,false,1500,1500));
		assertFalse(QQGroupPageReader.canSettle(true,false,6000,1499));
		assertFalse(QQGroupPageReader.canSettle(false,true,8000,8000));
		assertTrue(QQGroupPageReader.canSettle(true,false,6000,1500));
		assertTrue(QQGroupPageReader.canSettle(true,true,1500,1500));
	}

	private static JsonObject page(){
		var value=new JsonObject();
		value.addProperty("state","ready");
		value.addProperty("group_number",NUMBER);
		value.addProperty("name","Synthetic Group");
		return value;
	}

	private static JsonObject stat(String kind,String label,String text){
		var value=new JsonObject();
		value.addProperty("kind",kind);
		value.addProperty("label",label);
		value.addProperty("text",text);
		return value;
	}

	private static QQGroupRendered parse(JsonObject value){
		var body=new JsonObject();
		body.addProperty("id",ID);
		body.addProperty("group_number",NUMBER);
		body.addProperty("share_url",SHORT);
		body.addProperty("link_revision",1);
		body.add("observation_ticket",com.google.gson.JsonNull.INSTANCE);
		return QQGroupRendered.parse(value,new Gson().fromJson(body,QQGroupRequest.Invite.class),SHARE);
	}
}
