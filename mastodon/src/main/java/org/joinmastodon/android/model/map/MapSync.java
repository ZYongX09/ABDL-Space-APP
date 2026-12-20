package org.joinmastodon.android.model.map;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.TypeAdapter;
import com.google.gson.annotations.JsonAdapter;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonWriter;

import org.joinmastodon.android.api.ObjectValidationException;
import org.joinmastodon.android.model.BaseModel;
import org.joinmastodon.android.model.map.MapModels.Wire;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Read-only map sync v1. Tile keys refer to protected WGS84 display coordinates, not SDK tiles. */
public final class MapSync{
	private MapSync(){}
	public static final int MAX_TILES=16;
	private static final int MAX_POINTS=256, MAX_GROUPS=16, MAX_PATCH_POINTS=16;
	private static final Pattern KEY=Pattern.compile("(0|[1-9]|1[0-2])/(0|[1-9][0-9]{0,3})/(0|[1-9][0-9]{0,3})");
	private static final Pattern OPAQUE=Pattern.compile("[A-Za-z0-9_-]{1,1024}");
	private static final Pattern ANONYMOUS_ID=Pattern.compile("anon-[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");
	private static final Pattern ACCOUNT_ID=Pattern.compile("[1-9][0-9]{0,18}");

	public record TileRequest(String key, String token){
		// The default record representation would expose both the viewing area and its credential.
		@Override public String toString(){ return "TileRequest[redacted]"; }
	}

	private record Cell(int z, int x, int y){
		static Cell parse(String key){
			if(key==null) return null;
			Matcher m=KEY.matcher(key);
			if(!m.matches()) return null;
			int z=Integer.parseInt(m.group(1)), x=Integer.parseInt(m.group(2)), y=Integer.parseInt(m.group(3));
			return x<(2<<z) && y<(1<<z) ? new Cell(z,x,y) : null;
		}
		double halfSpan(){ return 90.0/(1<<z); }
		double centerLat(){ return (2*y+1)*halfSpan()-90; }
		double centerLng(){ return (2*x+1)*halfSpan()-180; }
		boolean contains(double lat, double lng){
			// Compare the edges directly: adding 180 before floor can round a tiny negative longitude up to 0.
			double half=halfSpan(), cx=centerLng(), cy=centerLat();
			return lng>=cx-half && (lng<cx+half || lng==180 && x==(2<<z)-1)
					&& lat>=cy-half && (lat<cy+half || lat==90 && y==(1<<z)-1);
		}
		boolean validGroups(List<MapModels.Group> groups){
			if(groups==null || groups.size()>MAX_GROUPS) return false;
			int level=Math.min(z+2,12), shift=level-z;
			Set<String> keys=new HashSet<>();
			for(MapModels.Group group:groups){
				if(group==null || group.count<=0 || !keys.add(group.key)) return false;
				Cell child=parse(group.key);
				if(child==null || child.z!=level || (child.x>>shift)!=x || (child.y>>shift)!=y
						|| !child.contains(group.lat,group.lng)) return false;
				if(!group.exact && (group.lat!=child.centerLat() || group.lng!=child.centerLng())) return false;
			}
			return true;
		}
	}

	private static boolean opaque(String value){ return value!=null && OPAQUE.matcher(value).matches(); }

	private static boolean validRequest(String intent, long version, List<TileRequest> requested, boolean enhanced){
		if(intent==null || !Wire.positiveSafeInteger(version) || requested==null || requested.isEmpty() || requested.size()>MAX_TILES
				|| "page".equals(intent) && requested.size()!=1) return false;
		Set<String> keys=new HashSet<>();
		int zoom=-1;
		for(TileRequest tile:requested){
			if(tile==null || !keys.add(tile.key)) return false;
			Cell cell=Cell.parse(tile.key);
			if(cell==null || zoom!=-1 && cell.z!=zoom) return false;
			zoom=cell.z;
			boolean allowed=switch(intent){
				case "open" -> tile.token==null;
				case "members" -> enhanced && requested.size()==1 && tile.token==null;
				case "extend" -> tile.token==null || opaque(tile.token);
				case "check", "refresh", "page" -> opaque(tile.token);
				default -> false;
			};
			if(!allowed) return false;
		}
		return true;
	}

	/** Build the wire object explicitly: never serialize the Java record, or include a null optional member. */
	public static JsonObject requestBody(String intent, long settingsVersion, List<TileRequest> tiles, String cursor){
		return requestBody(intent,settingsVersion,tiles,cursor,false);
	}
	public static JsonObject requestBody(String intent, long settingsVersion, List<TileRequest> tiles, String cursor, boolean enhanced){
		if(!validRequest(intent,settingsVersion,tiles,enhanced) || ("page".equals(intent) ? !opaque(cursor) : cursor!=null))
			throw new IllegalArgumentException("Invalid map sync request");
		JsonObject body=new JsonObject();
		body.addProperty("intent",intent);
		body.addProperty("settings_version",settingsVersion);
		JsonArray entries=new JsonArray();
		for(TileRequest tile:tiles){
			JsonObject entry=new JsonObject();
			entry.addProperty("key",tile.key);
			if(tile.token!=null) entry.addProperty("token",tile.token);
			entries.add(entry);
		}
		body.add("tiles",entries);
		if(cursor!=null) body.addProperty("cursor",cursor);
		return body;
	}

	@JsonAdapter(value=ReplyAdapter.class, nullSafe=false)
	public static class Reply extends BaseModel{
		public long settingsVersion, validForMs;
		public List<Tile> tiles;

		@Override public void postprocess() throws ObjectValidationException{
			super.postprocess();
			if(!valid()) throw Wire.invalid();
		}

		private boolean valid(){
			if(!Wire.positiveSafeInteger(settingsVersion) || validForMs<1 || validForMs>60_000 || tiles==null || tiles.isEmpty() || tiles.size()>MAX_TILES) return false;
			Set<String> keys=new HashSet<>(), ids=new HashSet<>();
			int zoom=-1;
			for(Tile tile:tiles){
				if(tile==null || !keys.add(tile.key) || !opaque(tile.token) || tile.points==null
						|| tile.points.size()>MAX_POINTS-ids.size() || (tile.complete ? tile.nextCursor!=null : !opaque(tile.nextCursor))) return false;
				Cell cell=Cell.parse(tile.key);
				if(cell==null || zoom!=-1 && cell.z!=zoom) return false;
				zoom=cell.z;
				if(tile.snapshotToken!=null && (!"replace".equals(tile.state) || !tile.complete || !opaque(tile.snapshotToken)
						|| tile.snapshotToken.equals(tile.token))) return false;
				boolean overview="overview".equals(tile.state), patch="patch".equals(tile.state);
				if(overview ? !cell.validGroups(tile.groups) : tile.groups!=null) return false;
				if(!"replace".equals(tile.state)){
					if(!tile.complete) return false;
					if(patch){
						if(tile.points.size()>MAX_PATCH_POINTS) return false;
					}else if(!tile.points.isEmpty() || !(overview || "unchanged".equals(tile.state) || "invalidate".equals(tile.state))) return false;
				}
				for(MapModels.Point point:tile.points){
					if(point==null || patch && point.anonymous || !cell.contains(point.lat,point.lng)
							|| !validIdentity(point) || !ids.add(point.id)) return false;
				}
			}
			return true;
		}

		public boolean matches(String intent, long settingsVersion, List<TileRequest> requested){
			return matches(intent,settingsVersion,requested,false);
		}

		/** Match by key, never by array position. Even a structurally valid reply may be for another request. */
		public boolean matches(String intent, long settingsVersion, List<TileRequest> requested, boolean enhanced){
			if(this.settingsVersion!=settingsVersion || !validRequest(intent,settingsVersion,requested,enhanced)
					|| !valid() || tiles.size()!=requested.size()) return false;
			Map<String,TileRequest> expected=new HashMap<>();
			for(TileRequest request:requested) expected.put(request.key,request);
			for(Tile tile:tiles){
				TileRequest request=expected.remove(tile.key);
				if(request==null || tile.snapshotToken!=null && (!enhanced || !"page".equals(intent))) return false;
				boolean matches=switch(tile.state){
					case "replace" -> request.token==null || "refresh".equals(intent)
							|| "page".equals(intent) && tile.token.equals(request.token);
					case "unchanged", "invalidate" -> !"page".equals(intent) && tile.token.equals(request.token);
					case "overview" -> enhanced && (request.token==null && ("open".equals(intent) || "extend".equals(intent))
							|| "refresh".equals(intent) && !tile.token.equals(request.token));
					case "patch" -> enhanced && "refresh".equals(intent) && !tile.token.equals(request.token);
					default -> false;
				};
				if(!matches) return false;
			}
			return expected.isEmpty();
		}
	}

	public static class Tile{
		public String key, state, token, nextCursor, snapshotToken;
		public boolean complete;
		public List<MapModels.Point> points;
		public List<MapModels.Group> groups;
	}

	private static boolean validIdentity(MapModels.Point point){
		MapModels.Account account=point.account;
		if(point.id==null || account==null || !MapModels.validPrecision(point.precisionLevel)) return false;
		if(point.anonymous) return ANONYMOUS_ID.matcher(point.id).matches() && account.id==null && account.username==null
				&& account.avatar==null && "附近用户".equals(account.displayName);
		return ACCOUNT_ID.matcher(point.id).matches() && point.id.equals(account.id) && account.username!=null && !account.username.isBlank();
	}

	/** This is a response-only DTO. In particular no account or token is serialized back to a request. */
	public static final class ReplyAdapter extends TypeAdapter<Reply>{
		@Override public Reply read(JsonReader in) throws IOException{
			JsonObject root=Wire.read(in);
			Wire.exact(root,"schema_version","coordinate_system","settings_version","valid_for_ms","tiles");
			if(Wire.positive(root,"schema_version")!=1 || !"wgs84".equals(Wire.string(root,"coordinate_system"))) throw Wire.invalid();
			Reply reply=new Reply();
			reply.settingsVersion=Wire.positive(root,"settings_version");
			reply.validForMs=Wire.positive(root,"valid_for_ms");
			reply.tiles=new ArrayList<>();
			int count=0;
			for(JsonElement element:Wire.array(root,"tiles")){
				if(reply.tiles.size()>=MAX_TILES) throw Wire.invalid();
				JsonObject item=Wire.object(element);
				Tile tile=new Tile();
				tile.state=Wire.string(item,"state");
				if("overview".equals(tile.state)){
					Wire.exact(item,"key","state","token","points","complete","next_cursor","groups");
					JsonArray groups=Wire.array(item,"groups");
					if(groups.size()>MAX_GROUPS) throw Wire.invalid();
					tile.groups=new ArrayList<>(groups.size());
					for(JsonElement group:groups) tile.groups.add(readGroup(Wire.object(group)));
				}else if(item.has("snapshot_token")){
					Wire.exact(item,"key","state","token","points","complete","next_cursor","snapshot_token");
					tile.snapshotToken=Wire.string(item,"snapshot_token");
				}else Wire.exact(item,"key","state","token","points","complete","next_cursor");
				tile.key=Wire.string(item,"key");
				tile.token=Wire.string(item,"token");
				tile.complete=Wire.bool(item,"complete");
				tile.nextCursor=Wire.nullableString(item,"next_cursor");
				tile.points=new ArrayList<>();
				for(JsonElement point:Wire.array(item,"points")){
					if(++count>MAX_POINTS) throw Wire.invalid();
					tile.points.add(readPoint(Wire.object(point)));
				}
				reply.tiles.add(tile);
			}
			reply.postprocess();
			return reply;
		}

		private static MapModels.Group readGroup(JsonObject item) throws ObjectValidationException{
			Wire.exact(item,"key","lat","lng","count","exact");
			MapModels.Group group=new MapModels.Group();
			group.key=Wire.string(item,"key");
			Cell child=Cell.parse(group.key);
			long count=Wire.positive(item,"count");
			if(child==null || count>Integer.MAX_VALUE) throw Wire.invalid();
			group.count=(int)count;
			group.exact=Wire.bool(item,"exact");
			// Check decimal bounds before conversion: rounding must not turn an offset into the center.
			double radius=group.exact ? child.halfSpan() : 0;
			group.lat=Wire.coordinate(item,"lat",child.centerLat()-radius,child.centerLat()+radius);
			group.lng=Wire.coordinate(item,"lng",child.centerLng()-radius,child.centerLng()+radius);
			return group;
		}

		private static MapModels.Point readPoint(JsonObject item) throws ObjectValidationException{
			Wire.exact(item,"id","lat","lng","precision_level","anonymous","account");
			MapModels.Point point=Wire.point(item);
			point.id=Wire.string(item,"id");
			JsonObject account=Wire.object(item.get("account"));
			point.account=new MapModels.Account();
			if(point.anonymous){
				Wire.exact(account,"display_name","username","avatar");
			}else{
				Wire.exact(account,"id","display_name","username","avatar");
				point.account.id=Wire.string(account,"id");
			}
			point.account.username=Wire.nullableString(account,"username");
			point.account.displayName=Wire.nullableString(account,"display_name");
			point.account.avatar=Wire.nullableString(account,"avatar");
			return point;
		}

		@Override public void write(JsonWriter out, Reply value) throws IOException{ throw Wire.invalid(); }
	}
}
