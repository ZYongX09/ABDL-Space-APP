package org.joinmastodon.android.ui.map;

import android.app.Application;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;

import org.joinmastodon.android.MastodonApp;
import org.joinmastodon.android.api.MastodonAPIController;
import org.joinmastodon.android.api.MastodonAPIRequest;
import org.joinmastodon.android.api.ObjectValidationException;
import org.joinmastodon.android.api.requests.map.MapRequest;
import org.joinmastodon.android.model.map.MapModels;
import org.joinmastodon.android.model.map.MapSync;
import org.joinmastodon.android.model.map.MapSync.Reply;
import org.joinmastodon.android.model.map.MapSync.TileRequest;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okio.Buffer;

import static org.junit.Assert.*;

/** Exercise the production Gson binding, encoded OkHttp bodies, and per-request response validation offline. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk=28, application=Application.class)
public class MapSyncContractTest{
	private static final String SETTINGS="""
			{"consent":{"accepted":true,"version":"map-presence-v2","required_version":"map-presence-v2",
			"accepted_version":"map-presence-v2","accepted_at":"2026-01-01T00:00:00Z","text":"fixture"},
			"visibility":"public","anonymous":false,"precision_level":"1km","fuzz_radius_m":200,
			"auto_refresh":false,"location_mode":"device","settings_version":7,"active":false,"point":null,
			"visibility_confirmed":true,"coordinate_system":"wgs84","map_scope":"nationwide",
			"can_view_nationwide":true,"can_choose_location":false,"baby_verified":true,"current_region":null,
			"capabilities":{"can_choose_visibility":false,"can_choose_city_precision":false,"can_stop_service":true,"map_sync":1}}
			""";
	private static final String STOPPED=SETTINGS.replace(",\"map_sync\":1","")
			.replace("\"accepted\":true","\"accepted\":false")
			.replace("\"accepted_version\":\"map-presence-v2\"","\"accepted_version\":null")
			.replace("\"accepted_at\":\"2026-01-01T00:00:00Z\"","\"accepted_at\":null")
			.replace("\"visibility_confirmed\":true","\"visibility_confirmed\":false").replace("public","hidden").replace("1km","200m");
	private static final String OWNER="""
			{"lat":0,"lng":90,"precision_level":"5km","anonymous":false,"location_mode":"device","region":{"id":"r1","name":null}}""";
	private static final String PERSON="""
			{"id":"42","account":{"id":"42","username":"sample","display_name":null,"avatar":null},"lat":0,"lng":0,"precision_level":"1km","anonymous":false}""";
	private static final String ANON="""
			{"id":"anon-12ab34cd-5678-4a00-900a-bbccddeeff00","account":{"display_name":"附近用户","username":null,"avatar":null},"lat":0,"lng":0,"precision_level":"city","anonymous":true}""";
	private static final String CENTER="""
			{"key":"2/4/2","lat":22.5,"lng":22.5,"count":3,"exact":false}""";
	private static final String EXACT="""
			{"key":"2/7/3","lat":90,"lng":180,"count":2147483647,"exact":true}""";
	private static final String EAST="0/1/0", WEST="0/0/0";
	private static final List<TileRequest> NEW=List.of(new TileRequest(EAST,null));
	private static final List<TileRequest> HELD=List.of(new TileRequest(EAST,"old_T-1"));
	private Gson gson;
	private Response ok;

	@Before public void setUp(){
		MastodonApp.context=RuntimeEnvironment.getApplication();
		gson=MastodonAPIController.gson;
		ok=new Response.Builder().request(new Request.Builder().url("https://map.example.test/api/v1/map/sync").build())
				.protocol(Protocol.HTTP_1_1).code(200).message("OK").build();
	}
	private static Object field(MapRequest<?> request,String name) throws Exception{
		Field field=MastodonAPIRequest.class.getDeclaredField(name);
		field.setAccessible(true);
		return field.get(request);
	}
	private static JsonObject body(MapRequest<?> request) throws Exception{
		var encoded=request.getRequestBody();
		assertEquals("application/json",encoded.contentType().toString());
		Buffer buffer=new Buffer();
		encoded.writeTo(buffer);
		return JsonParser.parseString(buffer.readUtf8()).getAsJsonObject();
	}
	private static void negotiated(MapRequest<?> request,String method,String path,Class<?> result,boolean enhanced) throws Exception{
		assertEquals(method,request.getMethod());
		assertEquals("/api/v1/map/"+path,request.getURL().getPath());
		assertNull(request.getURL().getQuery());
		assertEquals(result,field(request,"respClass"));
		var headers=(Map<?,?>)field(request,"headers");
		assertEquals("1",headers.get("X-Map-Sync"));
		if(enhanced) assertEquals("1",headers.get("X-Map-Features"));
		else assertFalse(headers.containsKey("X-Map-Features"));
		assertTrue(request.isSensitiveRequest());
		assertEquals(false,field(request,"cacheable"));
		assertEquals(128*1024,request.responseByteLimit());
	}
	private static String tile(String key,String state,String token,String points,String next){
		return "{\"key\":\""+key+"\",\"state\":\""+state+"\",\"token\":\""+token+"\",\"points\":["+points+
				"],\"complete\":"+(next==null)+",\"next_cursor\":"+(next==null ? "null" : "\""+next+"\"")+"}";
	}
	private static String replace(String key,String points){ return tile(key,"replace","new_T-2",points,null); }
	private static String patch(String key,String points){ return tile(key,"patch","new_T-2",points,null); }
	private static String overview(String key,String... groups){
		return tile(key,"overview","new_T-2","",null).replace("\"points\":[]","\"points\":[],\"groups\":["+String.join(",",groups)+"]");
	}
	private static String people(int first,int last){
		return IntStream.rangeClosed(first,last).mapToObj(i->PERSON.replace("\"42\"","\""+i+"\"")).collect(Collectors.joining(","));
	}
	private static String reply(String... tiles){
		return "{\"schema_version\":1,\"coordinate_system\":\"wgs84\",\"settings_version\":7,\"valid_for_ms\":60000,\"tiles\":["+String.join(",",tiles)+"]}";
	}
	private Reply parse(String json){ return gson.fromJson(json,Reply.class); }
	private void reject(String json){ assertThrows(JsonParseException.class,()->parse(json)); }
	private void rejectSettings(String json){ assertThrows(JsonParseException.class,()->gson.fromJson(json,MapModels.Settings.class)); }

	@Test public void settingsNegotiationIsExplicitAndOldServersStillWork() throws Exception{
		var old=MapRequest.settings();
		assertEquals("GET",old.getMethod());
		assertEquals("/api/v1/map/settings",old.getURL().getPath());
		assertNull(field(old,"headers"));
		assertNull(old.getRequestBody());
		var get=MapRequest.negotiatedSettings();
		negotiated(get,"GET","settings",MapModels.Settings.class,true);
		assertNull(get.getRequestBody());
		var put=MapRequest.updateSettings(Map.of("settings_version",7,"precision_level","5km"));
		negotiated(put,"PUT","settings",MapModels.Settings.class,true);
		assertEquals(JsonParser.parseString("{\"settings_version\":7,\"precision_level\":\"5km\"}"),body(put));
		String legacy=SETTINGS.replace(",\"map_sync\":1","").replace("\"active\":false,\"point\":null,","");
		var value=gson.fromJson(legacy,MapModels.Settings.class);
		get.validateAndPostprocessResponse(value,ok);
		put.validateAndPostprocessResponse(value,ok);
		assertEquals(0,value.capabilities.mapSync);
		assertEquals(0,value.capabilities.mapFeatures);
		assertTrue(MapModels.canStopService(value));
		assertTrue(gson.toJson(value).contains("\"settings_version\":7"));
		assertFalse(gson.toJson(value).contains("map_sync"));
		assertFalse(gson.toJson(value).contains("map_features"));
		var partial=gson.fromJson("{\"visibility\":\"friends\",\"capabilities\":{}}",MapModels.Settings.class);
		assertFalse(MapModels.canChooseVisibility(partial,"friends"));
		assertTrue(MapModels.canConfirmVisibility(partial,"friends"));
	}

	@Test public void featuresRequireExplicitSyncAndNeverFallBackOnMalformedNegotiation() throws Exception{
		String v1="\"map_sync\":1", both=v1+",\"map_features\":1";
		var syncOnly=gson.fromJson(SETTINGS,MapModels.Settings.class);
		assertEquals(0,syncOnly.capabilities.mapFeatures);
		assertFalse(gson.toJson(syncOnly).contains("map_features"));
		assertTrue(gson.toJson(syncOnly).contains(v1));
		var enabled=gson.fromJson(SETTINGS.replace(v1,both),MapModels.Settings.class);
		MapRequest.negotiatedSettings().validateAndPostprocessResponse(enabled,ok);
		MapRequest.updateSettings(Map.of()).validateAndPostprocessResponse(enabled,ok);
		assertEquals(1,enabled.capabilities.mapSync);
		assertEquals(1,enabled.capabilities.mapFeatures);
		assertEquals(1,gson.fromJson("{"+both+"}",MapModels.Capabilities.class).mapFeatures);
		assertTrue(gson.toJson(enabled).contains("\"map_features\":1"));
		for(String bad:List.of("0","-1","2","1.0","1e0","1.00000000000000001","\"1\"","false","null","{}","[]")){
			String caps=v1+",\"map_features\":"+bad;
			rejectSettings(SETTINGS.replace(v1,caps));
			assertThrows(JsonParseException.class,()->gson.fromJson("{"+caps+"}",MapModels.Capabilities.class));
		}
		for(String caps:List.of("\"map_features\":1","\"map_sync\":0,\"map_features\":1","\"map_sync\":true,\"map_features\":1",
				both+",\"map_featur\\u0065s\":1")){
			rejectSettings(SETTINGS.replace(v1,caps));
			assertThrows(JsonParseException.class,()->gson.fromJson("{"+caps+"}",MapModels.Capabilities.class));
		}
		rejectSettings(SETTINGS.replace(v1,both).replace("\"point\":null,",""));
		enabled.capabilities.mapSync=0;
		assertThrows(ObjectValidationException.class,enabled::postprocess);
		syncOnly.capabilities.mapFeatures=2;
		assertThrows(ObjectValidationException.class,syncOnly::postprocess);
	}

	@Test public void legacySelfNeedsAnExplicitConsistentSnapshotBeforeFirstPublication() throws Exception{
		var mine=MapRequest.mine();
		assertNull(field(mine,"headers"));
		String empty="{\"active\":false,\"point\":null}";
		var absent=gson.fromJson(empty,MapModels.Presence.class);
		mine.validateAndPostprocessResponse(absent,ok);
		assertFalse(absent.active);
		assertNull(absent.point);
		String active="{\"active\":true,\"settings_version\":7,\"map_scope\":\"nationwide\",\"point\":"+OWNER+"}";
		var stored=gson.fromJson(active,MapModels.Presence.class);
		mine.validateAndPostprocessResponse(stored,ok);
		assertTrue(stored.active);
		assertEquals(7,stored.settingsVersion);
		assertEquals("nationwide",stored.mapScope);
		assertEquals("r1",stored.point.region.id);
		assertEquals("5km",stored.point.precisionLevel);
		mine.validateAndPostprocessResponse(gson.fromJson("{\"active\":true,\"point\":{\"lat\":0,\"lng\":0,\"precision_level\":\"city\"}}",MapModels.Presence.class),ok);
		for(String bad:List.of("null","{}","{\"point\":null}","{\"active\":false}","{\"active\":true}",
				empty.replace("false","true"),empty.replace("false","0"),empty.replace("false","null"),empty.replace("false","\"false\""),
				empty.replace("false","true,\"active\":false"),empty.replace("null","null,\"point\":null"),active.replace("true","false"),
				active.replace(OWNER,"[]"),active.replace("\"lat\":0,",""),active.replace("\"lng\":90,",""),active.replace("\"lat\":0","\"lat\":\"0\""),
				active.replace("\"lng\":90","\"lng\":181"),active.replace("\"lat\":0","\"lat\":90.00000000000000001"),
				active.replace("\"lat\":0","\"lat\":0,\"lat\":0"),active.replace("\"precision_level\":\"5km\",",""),active.replace("5km","exact")))
			assertThrows(JsonParseException.class,()->gson.fromJson(bad,MapModels.Presence.class));
		stored.active=false;
		assertThrows(ObjectValidationException.class,()->mine.validateAndPostprocessResponse(stored,ok));
	}

	@Test public void withdrawalOnlyPermitsExactNonPublishingActionsAndFreezesTheBody() throws Exception{
		Map<String,Object> changes=new HashMap<>(Map.of("visibility","hidden"));
		var hide=MapRequest.updateSettings(changes);
		changes.put("visibility","public");
		changes.put("visibility_confirmed",true);
		assertTrue(hide.isSafetyWithdrawal());
		assertEquals(JsonParser.parseString("{\"visibility\":\"hidden\"}"),body(hide));
		assertTrue(MapRequest.delete().isSafetyWithdrawal());
		assertTrue(MapRequest.stopService().isSafetyWithdrawal());
		assertEquals(new JsonObject(),body(MapRequest.stopService()));
		for(MapRequest<?> other:List.of(MapRequest.settings(),MapRequest.negotiatedSettings(),MapRequest.mine(),
				MapRequest.updateSettings(changes),MapRequest.updateSettings(Map.of("visibility","hidden","visibility_confirmed",true)),
				MapRequest.updateSettings(Map.of("visibility","hidden","settings_version",7)),MapRequest.updateSettings(Map.of()),
				MapRequest.updatePresence(Map.of("visibility","hidden")),MapRequest.sync("open",7,NEW,null)))
			assertFalse(other.isSafetyWithdrawal());
	}

	@Test public void onlyStopRequiresAnExplicitResetEvenWithoutSyncNegotiation() throws Exception{
		var stop=MapRequest.stopService();
		assertEquals("POST",stop.getMethod());
		assertEquals("/api/v1/map/service/stop",stop.getURL().getPath());
		assertEquals(MapModels.Settings.class,field(stop,"respClass"));
		assertNull(field(stop,"headers"));
		assertEquals(new JsonObject(),body(stop));
		assertTrue(stop.isSafetyWithdrawal());
		assertTrue(stop.isSensitiveRequest());
		assertEquals(128*1024,stop.responseByteLimit());
		var reset=gson.fromJson(STOPPED,MapModels.Settings.class);
		stop.validateAndPostprocessResponse(reset,ok);
		assertEquals(0,reset.capabilities.mapSync);
		assertEquals(MapModels.Access.CONSENT,MapModels.accessFor(reset));
		assertFalse(gson.toJson(reset).contains("verified_stop_version"));
		assertThrows(ObjectValidationException.class,()->stop.validateAndPostprocessResponse(reset,ok.newBuilder().code(206).build()));
		assertThrows(ObjectValidationException.class,()->stop.validateAndPostprocessResponse(reset,ok.newBuilder().cacheResponse(ok).build()));
		assertThrows(ObjectValidationException.class,()->stop.validateAndPostprocessResponse(reset,ok.newBuilder().priorResponse(ok).build()));
		reset.settingsVersion++;
		assertThrows(ObjectValidationException.class,()->stop.validateAndPostprocessResponse(reset,ok));
		String incomplete=STOPPED.replace("\"active\":false,\"point\":null,","").replace("\"required_version\":\"map-presence-v2\",","");
		var legacy=gson.fromJson(incomplete,MapModels.Settings.class);
		MapRequest.settings().validateAndPostprocessResponse(legacy,ok);
		MapRequest.negotiatedSettings().validateAndPostprocessResponse(legacy,ok);
		MapRequest.updateSettings(Map.of("visibility","hidden")).validateAndPostprocessResponse(legacy,ok);
		assertThrows(ObjectValidationException.class,()->stop.validateAndPostprocessResponse(legacy,ok));
		String sync=STOPPED.replace("\"can_stop_service\":true","\"can_stop_service\":true,\"map_sync\":1");
		stop.validateAndPostprocessResponse(gson.fromJson(sync,MapModels.Settings.class),ok);
		String stale=sync.replace("\"accepted_version\":null","\"accepted_version\":\"map-presence-v1\"");
		assertThrows(ObjectValidationException.class,()->stop.validateAndPostprocessResponse(gson.fromJson(stale,MapModels.Settings.class),ok));
	}

	@Test public void stopRejectsMissingNullCoercedOrStaleResetEvidence() throws Exception{
		var stop=MapRequest.stopService();
		for(String key:List.of("consent","visibility","visibility_confirmed","active","point","settings_version","capabilities",
				"accepted","version","required_version","accepted_version","accepted_at","can_stop_service")){
			JsonObject root=JsonParser.parseString(STOPPED).getAsJsonObject();
			JsonObject parent=root.has(key) ? root : key.equals("can_stop_service") ? root.getAsJsonObject("capabilities") : root.getAsJsonObject("consent");
			boolean explicitNull=parent.remove(key).isJsonNull();
			var missing=gson.fromJson(root,MapModels.Settings.class);
			assertThrows(ObjectValidationException.class,()->stop.validateAndPostprocessResponse(missing,ok));
			if(!explicitNull){
				parent.add(key,null);
				var nulled=gson.fromJson(root,MapModels.Settings.class);
				assertThrows(ObjectValidationException.class,()->stop.validateAndPostprocessResponse(nulled,ok));
			}
		}
		for(String key:List.of("accepted","active","visibility_confirmed","can_stop_service")){
			String value=key.equals("can_stop_service") ? "true" : "false";
			String field="\""+key+"\":";
			for(String bad:List.of("\""+value+"\"",value.equals("true") ? "false" : "true")){
				var result=gson.fromJson(STOPPED.replace(field+value,field+bad),MapModels.Settings.class);
				assertThrows(ObjectValidationException.class,()->stop.validateAndPostprocessResponse(result,ok));
			}
			rejectSettings(STOPPED.replace(field,field+value+","+field));
		}
		for(String version:List.of("0","-1","7.0","7e0","\"7\"","9007199254740992")){
			var result=gson.fromJson(STOPPED.replace("\"settings_version\":7","\"settings_version\":"+version),MapModels.Settings.class);
			assertThrows(ObjectValidationException.class,()->stop.validateAndPostprocessResponse(result,ok));
		}
		for(String bad:List.of(STOPPED.replace("hidden","public"),STOPPED.replace("\"point\":null","\"point\":"+OWNER),
				STOPPED.replace("\"version\":\"map-presence-v2\"","\"version\":\"map-presence-v1\""),
				STOPPED.replace("\"required_version\":\"map-presence-v2\"","\"required_version\":\"map-presence-v1\""),
				STOPPED.replace("\"accepted_version\":null","\"accepted_version\":\"map-presence-v2\""),
				STOPPED.replace("\"accepted_at\":null","\"accepted_at\":\"2026-01-01T00:00:00Z\""),
				STOPPED.replace("\"point\":null,","\"verified_stop_version\":7,"))){
			var result=gson.fromJson(bad,MapModels.Settings.class);
			assertThrows(ObjectValidationException.class,()->stop.validateAndPostprocessResponse(result,ok));
		}
		rejectSettings(STOPPED.replace("\"required_version\":","\"required_versi\\u006fn\":null,\"required_version\":"));
		rejectSettings(STOPPED.replace("\"point\":null","\"point\":null,\"point\":null"));
	}

	@Test public void onlyExplicitNumericV1AndCompleteAuthorizationFieldsCanNegotiate(){
		for(String bad:List.of("0","2","-1","1.0","1e0","1.00000000000000001","\"1\"","true","null","{}","[]")){
			rejectSettings(SETTINGS.replace("\"map_sync\":1","\"map_sync\":"+bad));
			assertThrows(JsonParseException.class,()->gson.fromJson("{\"map_sync\":"+bad+"}",MapModels.Capabilities.class));
		}
		assertEquals(1,gson.fromJson("{\"map_sync\":1}",MapModels.Capabilities.class).mapSync);
		for(String key:List.of("active","point","consent","baby_verified","visibility_confirmed","location_mode","settings_version",
				"can_choose_location","can_view_nationwide","anonymous","auto_refresh","coordinate_system","map_scope","fuzz_radius_m")){
			JsonObject changed=JsonParser.parseString(SETTINGS).getAsJsonObject();
			changed.remove(key);
			rejectSettings(changed.toString());
		}
		for(String key:List.of("version","required_version","accepted_version","accepted","accepted_at")){
			JsonObject changed=JsonParser.parseString(SETTINGS).getAsJsonObject();
			changed.getAsJsonObject("consent").remove(key);
			rejectSettings(changed.toString());
		}
		for(String bad:List.of("\"active\":null","\"active\":\"false\"","\"active\":0","\"active\":true","\"active\":false,\"active\":false"))
			rejectSettings(SETTINGS.replace("\"active\":false",bad));
		for(String bad:List.of(SETTINGS.replace("\"point\":null","\"point\":null,\"point\":null"),
				SETTINGS.replace("\"point\":null","\"point\":"+OWNER),SETTINGS.replace("\"map_sync\":1","\"map_sync\":1,\"map_sync\":1"),
				SETTINGS.replace("\"accepted\":true","\"accepted\":false,\"accepted\":true"),SETTINGS.replace("\"accepted\":true","\"accepted\":\"true\""),
				SETTINGS.replace("\"accepted_version\":\"map-presence-v2\"","\"accepted_version\":null"),
				SETTINGS.replace("\"can_stop_service\":true,",""),SETTINGS.replace("\"can_choose_visibility\":false","\"can_choose_visibility\":1"),
				SETTINGS.replace("\"baby_verified\":true","\"baby_verified\":\"true\""),SETTINGS.replace("\"visibility_confirmed\":true","\"visibility_confirmed\":\"true\""),
				SETTINGS.replace("\"settings_version\":7","\"settings_version\":0"),SETTINGS.replace("wgs84","gcj02"))) rejectSettings(bad);
	}

	@Test public void ownerSnapshotDistinguishesNoPointFromAStoredCoarserDisplayPoint() throws Exception{
		var empty=gson.fromJson(SETTINGS,MapModels.Settings.class);
		MapRequest.negotiatedSettings().validateAndPostprocessResponse(empty,ok);
		assertEquals(1,empty.capabilities.mapSync);
		assertFalse(empty.active);
		assertNull(empty.point);
		assertTrue(MapModels.canPublishDeviceLocation(empty));
		String active=SETTINGS.replace("\"active\":false,\"point\":null","\"active\":true,\"point\":"+OWNER);
		var stored=gson.fromJson(active,MapModels.Settings.class);
		assertTrue(stored.active);
		assertEquals("5km",stored.point.precisionLevel);
		assertEquals("r1",stored.point.region.id);
		assertEquals(90,stored.point.lng,0);
		for(String point:List.of(OWNER.replace("\"lat\":0,",""),OWNER.replace("\"lat\":0","\"lat\":\"0\""),
				OWNER.replace("\"lng\":90","\"lng\":181"),OWNER.replace("\"lat\":0","\"lat\":1e999"),OWNER.replace("5km","200m"),
				OWNER.replace("device","pinned"),OWNER.replace("false","true"),OWNER.replace("\"id\":","\"id\":\"r2\",\"id\":")))
			rejectSettings(active.replace(OWNER,point));
		rejectSettings(active.replace("public","hidden"));
		rejectSettings(active.replace("\"visibility_confirmed\":true","\"visibility_confirmed\":false"));
		String unverified=SETTINGS.replace("\"baby_verified\":true","\"baby_verified\":false").replace("\"can_view_nationwide\":true","\"can_view_nationwide\":false");
		assertEquals(MapModels.Access.VERIFICATION,MapModels.accessFor(gson.fromJson(unverified,MapModels.Settings.class)));
		String noConsent=SETTINGS.replace("\"accepted\":true","\"accepted\":false").replace("\"accepted_version\":\"map-presence-v2\"","\"accepted_version\":null");
		assertEquals(MapModels.Access.CONSENT,MapModels.accessFor(gson.fromJson(noConsent,MapModels.Settings.class)));
	}

	@Test public void syncPostsOnlyCoarseTilesAndOpaqueCredentialsAndBindsTheOriginalRequest() throws Exception{
		List<TileRequest> entries=new ArrayList<>(NEW);
		var request=MapRequest.sync("open",7,entries,null);
		entries.set(0,new TileRequest(WEST,null));
		negotiated(request,"POST","sync",Reply.class,false);
		assertEquals(JsonParser.parseString("{\"intent\":\"open\",\"settings_version\":7,\"tiles\":[{\"key\":\"0/1/0\"}]}"),body(request));
		Reply valid=parse(reply(replace(EAST,PERSON+","+ANON)));
		request.validateAndPostprocessResponse(valid,ok);
		assertEquals(2,valid.tiles.get(0).points.size()); // two people at exactly the same coordinates
		assertEquals("sample",valid.tiles.get(0).points.get(0).account.username);
		assertTrue(valid.tiles.get(0).points.get(1).anonymous);
		assertThrows(ObjectValidationException.class,()->request.validateAndPostprocessResponse(parse(reply(replace(WEST,""))),ok));
		assertThrows(ObjectValidationException.class,()->request.validateAndPostprocessResponse(valid,ok.newBuilder().code(206).build()));
		assertThrows(ObjectValidationException.class,()->request.validateAndPostprocessResponse(valid,ok.newBuilder().cacheResponse(ok).build()));
		assertThrows(ObjectValidationException.class,()->request.validateAndPostprocessResponse(valid,ok.newBuilder().priorResponse(ok).build()));
		var page=MapRequest.sync("page",7,HELD,"cursor_A");
		negotiated(page,"POST","sync",Reply.class,false);
		assertEquals(JsonParser.parseString("{\"intent\":\"page\",\"settings_version\":7,\"tiles\":[{\"key\":\"0/1/0\",\"token\":\"old_T-1\"}],\"cursor\":\"cursor_A\"}"),body(page));
		assertFalse(HELD.get(0).toString().contains("old_T-1"));
		assertFalse(HELD.get(0).toString().contains(EAST));
		assertFalse(page.toString().contains("cursor_A"));
	}

	@Test public void newStatesRequireOptInAndAreBoundToIntentKeyAndFreshToken() throws Exception{
		String summary=overview(EAST,CENTER), delta=patch(EAST,PERSON);
		Reply overview=parse(reply(summary)), patch=parse(reply(delta));
		var entries=new ArrayList<>(NEW);
		var enhanced=MapRequest.sync("open",7,entries,null,true);
		entries.set(0,new TileRequest(WEST,null));
		negotiated(enhanced,"POST","sync",Reply.class,true);
		var basic=MapRequest.sync("open",7,NEW,null,false);
		negotiated(basic,"POST","sync",Reply.class,false);
		assertEquals(body(basic),body(enhanced));
		enhanced.validateAndPostprocessResponse(overview,ok);
		enhanced.validateAndPostprocessResponse(parse(reply(replace(EAST,PERSON))),ok);
		assertFalse(overview.matches("open",7,NEW));
		assertThrows(ObjectValidationException.class,()->basic.validateAndPostprocessResponse(overview,ok));
		assertFalse(overview.matches("open",8,NEW,true));
		assertTrue(overview.matches("extend",7,NEW,true));
		assertFalse(patch.matches("open",7,NEW,true));
		assertFalse(patch.matches("extend",7,NEW,true));
		for(Reply result:List.of(overview,patch)){
			assertFalse(result.matches("refresh",7,HELD));
			assertFalse(result.matches("refresh",7,HELD,false));
			assertFalse(result.matches("refresh",7,NEW,true));
			assertFalse(result.matches("refresh",7,List.of(new TileRequest(EAST,"new_T-2")),true));
			assertFalse(result.matches("refresh",7,List.of(new TileRequest(WEST,"old_T-1")),true));
			for(String intent:List.of("check","extend","page")) assertFalse(result.matches(intent,7,HELD,true));
			assertThrows(ObjectValidationException.class,()->MapRequest.sync("refresh",7,HELD,null).validateAndPostprocessResponse(result,ok));
			MapRequest.sync("refresh",7,HELD,null,true).validateAndPostprocessResponse(result,ok);
		}
		var mixed=List.of(new TileRequest(WEST,"west_1"),NEW.get(0));
		Reply result=parse(reply(summary,tile(WEST,"unchanged","west_1","",null)));
		MapRequest.sync("extend",7,mixed,null,true).validateAndPostprocessResponse(result,ok);
		assertFalse(result.matches("extend",7,mixed));
		assertFalse(result.matches("extend",7,List.of(new TileRequest(WEST,"wrong"),NEW.get(0)),true));
	}

	@Test public void membersOnlyOpensOneNewCellAndContinuesWithRegularPages() throws Exception{
		var members=MapRequest.sync("members",7,NEW,null,true);
		negotiated(members,"POST","sync",Reply.class,true);
		assertEquals(JsonParser.parseString("{\"intent\":\"members\",\"settings_version\":7,\"tiles\":[{\"key\":\"0/1/0\"}]}"),body(members));
		assertThrows(IllegalArgumentException.class,()->MapRequest.sync("members",7,NEW,null));
		assertThrows(IllegalArgumentException.class,()->MapRequest.sync("members",7,NEW,null,false));
		assertThrows(IllegalArgumentException.class,()->MapSync.requestBody("members",7,NEW,null));
		assertThrows(IllegalArgumentException.class,()->MapRequest.sync("members",7,HELD,null,true));
		assertThrows(IllegalArgumentException.class,()->MapRequest.sync("members",7,NEW,"cursor",true));
		assertThrows(IllegalArgumentException.class,()->MapRequest.sync("members",7,List.of(NEW.get(0),new TileRequest(WEST,null)),null,true));
		Reply first=parse(reply(tile(EAST,"replace","old_T-1",PERSON,"cursor")));
		assertFalse(first.matches("members",7,NEW));
		assertFalse(first.matches("members",7,HELD,true));
		members.validateAndPostprocessResponse(first,ok);
		members.validateAndPostprocessResponse(parse(reply(replace(EAST,""))),ok);
		var page=MapRequest.sync("page",7,HELD,"cursor",true);
		negotiated(page,"POST","sync",Reply.class,true);
		assertEquals(body(MapRequest.sync("page",7,HELD,"cursor")),body(page));
		page.validateAndPostprocessResponse(parse(reply(tile(EAST,"replace","old_T-1",ANON,null))),ok);
		assertThrows(ObjectValidationException.class,()->page.validateAndPostprocessResponse(first,ok));
		assertThrows(ObjectValidationException.class,()->page.validateAndPostprocessResponse(parse(reply(replace(EAST,ANON))),ok));
		for(String item:List.of(overview(EAST),patch(EAST,""),tile(EAST,"unchanged","old_T-1","",null),tile(EAST,"invalidate","old_T-1","",null))){
			Reply result=parse(reply(item));
			assertThrows(ObjectValidationException.class,()->members.validateAndPostprocessResponse(result,ok));
			assertThrows(ObjectValidationException.class,()->page.validateAndPostprocessResponse(result,ok));
		}
	}

	@Test public void snapshotProofIsOnlyAcceptedOnTheLastEnhancedPage() throws Exception{
		String last=tile(EAST,"replace","old_T-1",PERSON,null);
		String proof=last.replace("\"next_cursor\":null","\"next_cursor\":null,\"snapshot_token\":\"ready_2\"");
		Reply result=parse(reply(proof));
		assertEquals("ready_2",result.tiles.get(0).snapshotToken);
		assertTrue(result.matches("page",7,HELD,true));
		assertFalse(result.matches("page",7,HELD,false));
		assertFalse(result.matches("refresh",7,HELD,true));
		assertFalse(result.matches("members",7,NEW,true));
		reject(reply(proof.replace("ready_2","old_T-1")));
		reject(reply(proof.replace("ready_2","invalid.proof")));
		reject(reply(proof.replace("\"ready_2\"","null")));
		reject(reply(proof.replace("\"complete\":true","\"complete\":false").replace("\"next_cursor\":null","\"next_cursor\":\"more\"")));
	}

	@Test public void malformedRequestsFailBeforeIo(){
		for(String key:Arrays.asList(null,"","0/0/1","0/2/0","1/0/2","12/8192/0","12/0/4096","13/0/0","1/1/-1","01/1/0","1/01/0","1/1/00","0/1/0/","0/1/0\n","0/1/+0","0/1/0?lat=1"))
			assertThrows(IllegalArgumentException.class,()->MapRequest.sync("open",7,List.of(new TileRequest(key,null)),null));
		assertThrows(IllegalArgumentException.class,()->MapRequest.sync("open",7,null,null));
		assertThrows(IllegalArgumentException.class,()->MapRequest.sync("open",7,List.of(),null));
		assertThrows(IllegalArgumentException.class,()->MapRequest.sync("open",7,Arrays.asList(NEW.get(0),null),null));
		assertThrows(IllegalArgumentException.class,()->MapRequest.sync("open",7,List.of(NEW.get(0),NEW.get(0)),null));
		assertThrows(IllegalArgumentException.class,()->MapRequest.sync("open",7,List.of(NEW.get(0),new TileRequest("1/2/1",null)),null));
		List<TileRequest> many=IntStream.range(0,17).mapToObj(i->new TileRequest("4/"+i+"/0",null)).collect(Collectors.toList());
		MapRequest.sync("open",7,many.subList(0,16),null);
		assertThrows(IllegalArgumentException.class,()->MapRequest.sync("open",7,many,null));
		for(String intent:Arrays.asList(null,"","unknown","OPEN","check","refresh","page"))
			assertThrows(IllegalArgumentException.class,()->MapRequest.sync(intent,7,NEW,null));
		assertThrows(IllegalArgumentException.class,()->MapRequest.sync("open",0,NEW,null));
		assertThrows(IllegalArgumentException.class,()->MapRequest.sync("open",9_007_199_254_740_992L,NEW,null));
		MapRequest.sync("open",9_007_199_254_740_991L,NEW,null);
		assertThrows(IllegalArgumentException.class,()->MapRequest.sync("open",7,HELD,null));
		assertThrows(IllegalArgumentException.class,()->MapRequest.sync("extend",7,NEW,"cursor"));
		assertThrows(IllegalArgumentException.class,()->MapRequest.sync("page",7,NEW,"cursor"));
		assertThrows(IllegalArgumentException.class,()->MapRequest.sync("page",7,HELD,null));
		assertThrows(IllegalArgumentException.class,()->MapRequest.sync("page",7,List.of(HELD.get(0),new TileRequest(WEST,"other")),"cursor"));
		for(String secret:List.of(""," ","a.b","x=","a/b","foo\n","+","a".repeat(1025))){
			assertThrows(IllegalArgumentException.class,()->MapRequest.sync("check",7,List.of(new TileRequest(EAST,secret)),null));
			assertThrows(IllegalArgumentException.class,()->MapRequest.sync("page",7,HELD,secret));
		}
		MapRequest.sync("page",7,List.of(new TileRequest(EAST,"a".repeat(1024))),"_".repeat(1024));
	}

	@Test public void intentAndPerKeyTokensAreCheckedWithoutAssumingTileOrder() throws Exception{
		String unchanged=tile(EAST,"unchanged","old_T-1","",null);
		String invalidated=tile(EAST,"invalidate","old_T-1","",null);
		String changed=replace(EAST,PERSON);
		for(String state:List.of(unchanged,invalidated)){
			Reply result=parse(reply(state));
			for(String intent:List.of("check","extend","refresh")) assertTrue(result.matches(intent,7,HELD));
			assertFalse(result.matches("open",7,NEW));
			assertFalse(result.matches("page",7,HELD));
			assertFalse(result.matches("check",7,List.of(new TileRequest(EAST,"wrong"))));
			reject(reply(state.replace("\"points\":[]","\"points\":["+PERSON+"]")));
			reject(reply(state.replace("true,\"next_cursor\":null","false,\"next_cursor\":\"x\"")));
		}
		Reply replacement=parse(reply(changed));
		assertTrue(replacement.matches("open",7,NEW));
		assertTrue(replacement.matches("refresh",7,HELD));
		assertFalse(replacement.matches("check",7,HELD));
		assertFalse(replacement.matches("extend",7,HELD));
		assertFalse(replacement.matches("open",8,NEW));
		assertFalse(replacement.matches("open",7,null));
		assertThrows(ObjectValidationException.class,()->MapRequest.sync("check",7,HELD,null).validateAndPostprocessResponse(replacement,ok));
		var mixed=List.of(HELD.get(0),new TileRequest(WEST,null));
		var extend=MapRequest.sync("extend",7,mixed,null);
		Reply result=parse(reply(replace(WEST,""),unchanged));
		extend.validateAndPostprocessResponse(result,ok);
		assertFalse(replacement.matches("extend",7,mixed));
		assertFalse(result.matches("check",7,HELD));
		assertFalse(result.matches("extend",7,List.of(new TileRequest(EAST,null),new TileRequest(WEST,"old_T-1"))));
		reject(reply(changed,changed));
		reject(reply(changed,replace("1/0/0","")));
	}

	@Test public void pageRequiresSameTokenProgressAndExactCompletionAndPreserves409Reset() throws Exception{
		var page=MapRequest.sync("page",7,HELD,"before");
		String more=tile(EAST,"replace","old_T-1",PERSON,"after");
		page.validateAndPostprocessResponse(parse(reply(more)),ok);
		page.validateAndPostprocessResponse(parse(reply(tile(EAST,"replace","old_T-1",PERSON,null))),ok);
		for(String invalid:List.of(more.replace("after","before"),more.replace("old_T-1","different")))
			assertThrows(ObjectValidationException.class,()->page.validateAndPostprocessResponse(parse(reply(invalid)),ok));
		reject(reply(more.replace("\"complete\":false","\"complete\":true")));
		reject(reply(more.replace("\"after\"","null")));
		reject(reply(more.replace("after","invalid.cursor")));
		var error=(MapRequest.MapErrorResponse)page.deserializeError(JsonParser.parseString("{\"code\":\"map_sync_reset\",\"error\":\"reset\"}").getAsJsonObject(),409);
		assertEquals(409,error.httpStatus);
		assertEquals("map_sync_reset",error.code);
	}

	@Test public void responseRequiresEveryTypedFieldAndRejectsDuplicatesBeforeTreeBinding(){
		String valid=reply(replace(EAST,PERSON));
		for(String name:List.of("schema_version","settings_version","valid_for_ms","coordinate_system","tiles","state","token","key","points","complete","next_cursor","lat","lng","precision_level","anonymous","account","username")){
			String member="\""+name+"\":";
			reject(valid.replace(member,member+"null,"+member));
		}
		for(String key:List.of("key","state","token","complete","next_cursor","points")){
			JsonObject changed=JsonParser.parseString(valid).getAsJsonObject();
			changed.getAsJsonArray("tiles").get(0).getAsJsonObject().remove(key);
			reject(changed.toString());
		}
		for(String malformed:List.of("null","{}",reply(),valid.replace("wgs84","WGS84"),valid.replace("\"schema_version\":1","\"schema_version\":2"),
				valid.replace("\"settings_version\":7","\"settings_version\":\"7\""),valid.replace("\"settings_version\":7","\"settings_version\":9223372036854775808"),
				valid.replace("\"complete\":true","\"complete\":\"true\""),valid.replace("\"anonymous\":false","\"anonymous\":0"),
				valid.replace("\"new_T-2\"","123"),valid.replace("new_T-2","a.b"),valid.replace("\"replace\"","\"reset\""),
				valid.replace("\"lat\":0","\"lat\":\"0\""),valid.replace("\"lat\":0","\"raw_lat\":1,\"lat\":0"),valid.replace("1km","exact"),
				valid.replace("\"username\":\"sample\"","\"username\":true"),valid.replace("\"id\":\"42\"","\"id\":42"),
				valid.replace("\"display_name\":null","\"display_name\":42"),valid.replace("\"avatar\":null","\"avatar\":[]"),
				valid.replace("\"points\":","\"points\":[],\"po\\u0069nts\":"),valid+" {}")) reject(malformed);
		for(String expiry:List.of("0","-1","60001","1.5","1e0","null","\"10\"")) reject(valid.replace("60000",expiry));
		assertEquals(1,parse(valid.replace("60000","1")).validForMs);
	}

	@Test public void worldEdgesAreClampedButInternalEdgesAreHalfOpen(){
		for(String[] test:List.of(new String[]{"0/0/0","-90","-180"},new String[]{"0/1/0","90","180"},
				new String[]{"1/2/1","0","0"},new String[]{"1/1/0","-0.001","-0.001"},new String[]{"1/3/1","0","90"},
				new String[]{"12/8191/4095","90","180"},new String[]{"12/0/0","-90","-180"})){
			String member=PERSON.replace("\"lat\":0","\"lat\":"+test[1]).replace("\"lng\":0","\"lng\":"+test[2]);
			assertTrue(parse(reply(replace(test[0],member))).matches("open",7,List.of(new TileRequest(test[0],null))));
		}
		for(String key:List.of(WEST,"1/2/0","1/1/1","1/3/1","12/8191/4095","13/0/0","0/2/0")) reject(reply(replace(key,PERSON)));
		for(String bad:List.of("1e999","NaN","Infinity","-91","90.00000000000000001"))
			reject(reply(replace(EAST,PERSON.replace("\"lat\":0","\"lat\":"+bad))));
		reject(reply(replace(EAST,PERSON.replace("\"lng\":0","\"lng\":181"))));
		Reply changed=parse(reply(replace(EAST,PERSON)));
		changed.tiles.get(0).points.get(0).lng=Double.NaN;
		assertFalse(changed.matches("open",7,NEW));
	}

	@Test public void overviewUsesProtectedCentersOrExactLocationsAndCapsChildZoom(){
		var tile=parse(reply(overview(EAST,CENTER,EXACT))).tiles.get(0);
		assertTrue(tile.points.isEmpty());
		assertTrue(tile.complete);
		assertNull(tile.nextCursor);
		assertEquals(2,tile.groups.size());
		MapModels.Group center=tile.groups.get(0),exact=tile.groups.get(1);
		assertEquals("2/4/2",center.key);
		assertFalse(center.exact);
		assertEquals(3,center.count);
		assertEquals(22.5,center.lat,0);
		assertEquals(22.5,center.lng,0);
		assertTrue(exact.exact);
		assertEquals(Integer.MAX_VALUE,exact.count);
		assertEquals(90,exact.lat,0);
		assertEquals(180,exact.lng,0);
		assertTrue(parse(reply(overview(EAST))).tiles.get(0).groups.isEmpty());
		String[] full=IntStream.range(0,16).mapToObj(i->CENTER.replace("2/4/2","2/"+(4+i%4)+"/"+(i/4))
				.replace("\"lat\":22.5","\"lat\":"+(-67.5+45*(i/4))).replace("\"lng\":22.5","\"lng\":"+(22.5+45*(i%4)))).toArray(String[]::new);
		assertEquals(16,parse(reply(overview(EAST,full))).tiles.get(0).groups.size());
		reject(reply(overview(EAST,String.join(",",full),EXACT)));
		String last="12/8191/4095";
		for(String parent:List.of("10/2047/1023","11/4095/2047",last)){
			var refs=List.of(new TileRequest(parent,null));
			assertTrue(parse(reply(overview(parent,EXACT.replace("2/7/3",last)))).matches("open",7,refs,true));
			String midpoint=CENTER.replace("2/4/2",last).replace("\"lat\":22.5","\"lat\":89.97802734375").replace("\"lng\":22.5","\"lng\":179.97802734375");
			assertTrue(parse(reply(overview(parent,midpoint))).matches("open",7,refs,true));
			reject(reply(overview(parent,EXACT.replace("2/7/3","11/4095/2047"))));
		}
		String origin=CENTER.replace("false","true").replace("22.5","0");
		assertTrue(parse(reply(overview(EAST,origin))).matches("open",7,NEW,true));
		reject(reply(overview(EAST,origin.replace("2/4/2","2/4/1"))));
		reject(reply(overview(WEST,origin.replace("2/4/2","2/3/2"))));
		reject(reply(overview(EAST,CENTER.replace("2/4/2","2/3/2").replace("\"lng\":22.5","\"lng\":-22.5"))));
		reject(reply(overview("1/2/0",origin.replace("2/4/2","3/8/4"))));
	}

	@Test public void overviewRequiresStrictChildShapeNumbersAndUniqueness(){
		String valid=reply(overview(EAST,CENTER));
		for(String member:List.of("key","lat","lng","count","exact")){
			JsonObject missing=JsonParser.parseString(CENTER).getAsJsonObject();
			missing.remove(member);
			reject(valid.replace(CENTER,missing.toString()));
			String field="\""+member+"\":";
			reject(valid.replace(CENTER,CENTER.replace(field,field+"null,"+field)));
		}
		for(String count:List.of("0","-1","1.0","1e0","1.00000000000000001","2147483648","9007199254740992","\"1\"","true","null"))
			reject(valid.replace("\"count\":3","\"count\":"+count));
		for(String bad:List.of("null","{}","[]",CENTER.replace("false","\"false\""),CENTER.replace("false","0"),
				CENTER.replace("\"count\":","\"co\\u0075nt\":3,\"count\":"),CENTER.replace("\"count\":","\"id\":\"42\",\"count\":"),
				CENTER.replace("2/4/2","2/04/2"),CENTER.replace("2/4/2","1/2/1").replace("false","true"),CENTER.replace("2/4/2","2/8/2"),
				CENTER.replace("22.5","22.50000000000000001"),CENTER.replace("22.5","22.49"),CENTER.replace("22.5","\"22.5\""),
				CENTER.replace("false","true").replace("22.5","45"),CENTER.replace("false","true").replace("22.5","-1e-400"),
				EXACT.replace("90","90.00000000000000001"),EXACT.replace("180","181"),EXACT.replace("180","1e999"),EXACT.replace("90","NaN")))
			reject(valid.replace(CENTER,bad));
		reject(reply(overview(EAST,CENTER,CENTER.replace("false","true"))));
		reject(reply(tile(EAST,"overview","t","",null)));
		reject(valid.replace("["+CENTER+"]","null"));
		reject(valid.replace("\"groups\":","\"groups\":[],\"groups\":"));
		reject(valid.replace("\"points\":[]","\"points\":["+PERSON+"]"));
		reject(valid.replace("true,\"next_cursor\":null","false,\"next_cursor\":\"cursor\""));
		for(String state:List.of("replace","unchanged","invalidate","patch")){
			String unexpected=reply(overview(EAST)).replace("overview",state);
			reject(unexpected);
			reject(unexpected.replace("\"groups\":[]","\"groups\":null"));
		}
	}

	@Test public void patchOnlyCarriesCompleteSmallIdentifiedChangesWithinReplyBudget(){
		assertTrue(parse(reply(patch(EAST,""))).matches("refresh",7,HELD,true));
		var delta=parse(reply(patch(EAST,people(1,16)))).tiles.get(0);
		assertEquals(16,delta.points.size());
		assertNull(delta.groups);
		reject(reply(patch(EAST,people(1,17))));
		reject(reply(tile(EAST,"patch","t",PERSON,"cursor")));
		reject(reply(patch(EAST,ANON)));
		reject(reply(patch(EAST,PERSON+","+PERSON)));
		reject(reply(patch(EAST,PERSON.replace("\"account\":{\"id\":\"42\"","\"account\":{\"id\":\"43\""))));
		reject(reply(patch(WEST,PERSON)));
		reject(reply(patch(EAST,PERSON),replace(WEST,PERSON.replace("\"lng\":0","\"lng\":-1"))));
		String full=people(1,240).replace("\"lng\":0","\"lng\":-1");
		assertEquals(2,parse(reply(replace(WEST,full),patch(EAST,people(241,256)))).tiles.size());
		reject(reply(replace(WEST,full+","+ANON.replace("\"lng\":0","\"lng\":-1")),patch(EAST,people(241,256))));
	}

	@Test public void enhancedMatchesRevalidatesSyntheticAndMutatedTiles(){
		Reply summary=parse(reply(overview(EAST,CENTER)));
		var block=summary.tiles.get(0);
		var group=block.groups.get(0);
		group.lat=Double.NaN;
		assertFalse(summary.matches("open",7,NEW,true));
		group.lat=1;
		assertFalse(summary.matches("open",7,NEW,true));
		group.exact=true;
		assertTrue(summary.matches("open",7,NEW,true));
		group.count=0;
		assertFalse(summary.matches("open",7,NEW,true));
		group.count=1;
		block.groups=List.of(group,group);
		assertFalse(summary.matches("open",7,NEW,true));
		block.groups=null;
		assertFalse(summary.matches("open",7,NEW,true));
		Reply delta=parse(reply(patch(EAST,PERSON)));
		delta.tiles.get(0).groups=List.of();
		assertFalse(delta.matches("refresh",7,HELD,true));
		delta.tiles.get(0).groups=null;
		delta.tiles.get(0).points=parse(reply(replace(EAST,ANON))).tiles.get(0).points;
		assertFalse(delta.matches("refresh",7,HELD,true));
	}

	@Test public void anonymityIsTheExactPlaceholderNotJustAFlagAndIdentityCannotRepeat(){
		for(String bad:List.of(ANON.replace("anon-",""),ANON.replace("附近用户","actual name"),
				ANON.replace("\"username\":null","\"username\":\"secret\""),ANON.replace("\"avatar\":null","\"avatar\":\"https://example.test/avatar\""),
				ANON.replace("\"avatar\":null","\"avatar\":null,\"id\":\"42\""),ANON.replace("\"account\":","\"user_id\":42,\"account\":"),
				ANON.replace("true","false"),PERSON.replace("false","true"),PERSON.replace("\"account\":{\"id\":\"42\"","\"account\":{\"id\":\"43\"")))
			reject(reply(replace(EAST,bad)));
		reject(reply(replace(EAST,PERSON+","+PERSON)));
		reject(reply(replace(EAST,ANON+","+ANON)));
		reject(reply(replace(EAST,PERSON),replace(WEST,PERSON.replace("\"lng\":0","\"lng\":-1"))));
	}

	@Test public void countLimitIsPerReplyNotPerTileAndSyntheticRepliesAreChecked(){
		String people=IntStream.rangeClosed(1,256).mapToObj(i->PERSON.replace("\"42\"","\""+i+"\"")).collect(Collectors.joining(","));
		assertEquals(256,parse(reply(replace(EAST,people))).tiles.get(0).points.size());
		reject(reply(replace(EAST,people),replace(WEST,ANON.replace("\"lng\":0","\"lng\":-1"))));
		var synthetic=new Reply();
		synthetic.settingsVersion=7;
		synthetic.validForMs=1;
		var tile=new MapSync.Tile();
		tile.key=EAST; tile.state="replace"; tile.token="t"; tile.points=List.of(); tile.complete=true;
		synthetic.tiles=List.of(tile);
		assertTrue(synthetic.matches("open",7,NEW));
		tile.points=null;
		assertFalse(synthetic.matches("open",7,NEW));
	}
}
