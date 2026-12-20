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
	private static final String OWNER="""
			{"lat":0,"lng":90,"precision_level":"5km","anonymous":false,"location_mode":"device","region":{"id":"r1","name":null}}""";
	private static final String PERSON="""
			{"id":"42","account":{"id":"42","username":"sample","display_name":null,"avatar":null},"lat":0,"lng":0,"precision_level":"1km","anonymous":false}""";
	private static final String ANON="""
			{"id":"anon-12ab34cd-5678-4a00-900a-bbccddeeff00","account":{"display_name":"附近用户","username":null,"avatar":null},"lat":0,"lng":0,"precision_level":"city","anonymous":true}""";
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
	private static void negotiated(MapRequest<?> request,String method,String path,Class<?> result) throws Exception{
		assertEquals(method,request.getMethod());
		assertEquals("/api/v1/map/"+path,request.getURL().getPath());
		assertNull(request.getURL().getQuery());
		assertEquals(result,field(request,"respClass"));
		assertEquals("1",((Map<?,?>)field(request,"headers")).get("X-Map-Sync"));
		assertTrue(request.isSensitiveRequest());
		assertEquals(false,field(request,"cacheable"));
		assertEquals(128*1024,request.responseByteLimit());
	}
	private static String tile(String key,String state,String token,String points,String next){
		return "{\"key\":\""+key+"\",\"state\":\""+state+"\",\"token\":\""+token+"\",\"points\":["+points+
				"],\"complete\":"+(next==null)+",\"next_cursor\":"+(next==null ? "null" : "\""+next+"\"")+"}";
	}
	private static String replace(String key,String points){ return tile(key,"replace","new_T-2",points,null); }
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
		negotiated(get,"GET","settings",MapModels.Settings.class);
		assertNull(get.getRequestBody());
		var put=MapRequest.updateSettings(Map.of("settings_version",7,"precision_level","5km"));
		negotiated(put,"PUT","settings",MapModels.Settings.class);
		assertEquals(JsonParser.parseString("{\"settings_version\":7,\"precision_level\":\"5km\"}"),body(put));
		String legacy=SETTINGS.replace(",\"map_sync\":1","").replace("\"active\":false,\"point\":null,","");
		var value=gson.fromJson(legacy,MapModels.Settings.class);
		get.validateAndPostprocessResponse(value,ok);
		put.validateAndPostprocessResponse(value,ok);
		assertEquals(0,value.capabilities.mapSync);
		assertTrue(MapModels.canStopService(value));
		assertTrue(gson.toJson(value).contains("\"settings_version\":7"));
		assertFalse(gson.toJson(value).contains("map_sync"));
		var partial=gson.fromJson("{\"visibility\":\"friends\",\"capabilities\":{}}",MapModels.Settings.class);
		assertFalse(MapModels.canChooseVisibility(partial,"friends"));
		assertTrue(MapModels.canConfirmVisibility(partial,"friends"));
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
		negotiated(request,"POST","sync",Reply.class);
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
		negotiated(page,"POST","sync",Reply.class);
		assertEquals(JsonParser.parseString("{\"intent\":\"page\",\"settings_version\":7,\"tiles\":[{\"key\":\"0/1/0\",\"token\":\"old_T-1\"}],\"cursor\":\"cursor_A\"}"),body(page));
		assertFalse(HELD.get(0).toString().contains("old_T-1"));
		assertFalse(HELD.get(0).toString().contains(EAST));
		assertFalse(page.toString().contains("cursor_A"));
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
