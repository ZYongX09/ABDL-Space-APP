package org.joinmastodon.android.model.map;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import com.google.gson.TypeAdapter;
import com.google.gson.TypeAdapterFactory;
import com.google.gson.annotations.JsonAdapter;
import com.google.gson.annotations.SerializedName;
import com.google.gson.reflect.TypeToken;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonWriter;

import org.joinmastodon.android.api.ObjectValidationException;
import org.joinmastodon.android.model.BaseModel;

import java.io.IOException;
import java.math.BigDecimal;
import java.util.List;

/** DTOs for the first map presence API. No map SDK or rendered map state is represented here. */
public final class MapModels{
	private MapModels(){}

	public static final String CONSENT_VERSION="map-presence-v2";
	public enum Access{ LOADING, CONSENT, VERIFICATION, VISIBILITY, READY, ERROR }

	/** Missing, legacy or unknown terms fail closed: this client only presents the v2 text. */
	public static boolean consentAccepted(Consent consent){
		return consent!=null && consent.accepted && CONSENT_VERSION.equals(consent.version)
				&& CONSENT_VERSION.equals(consent.acceptedVersion);
	}
	public static Access accessFor(Settings settings){
		if(settings==null) return Access.LOADING;
		if(!consentAccepted(settings.consent)) return Access.CONSENT;
		if(!settings.babyVerified) return Access.VERIFICATION;
		return settings.visibilityConfirmed?Access.READY:Access.VISIBILITY;
	}
	public static boolean allowsPersonalData(Access access){ return access==Access.READY; }
	public static boolean allowsBaseMap(Access access){ return access==Access.READY || access==Access.VERIFICATION || access==Access.VISIBILITY; }
	/** Missing capabilities fail closed; browsing and safe withdrawal never require sponsorship. */
	public static boolean canChooseVisibility(Settings settings,String value){
		return settings!=null && validVisibility(value) && ("public".equals(value)
				|| settings.capabilities!=null && settings.capabilities.canChooseVisibility);
	}
	public static boolean canConfirmVisibility(Settings settings,String value){
		return canChooseVisibility(settings,value) || settings!=null && validVisibility(value) && value.equals(settings.visibility);
	}
	public static boolean canChoosePrecision(Settings settings,String value){
		return settings!=null && validPrecision(value) && (!"city".equals(value) || "city".equals(settings.precisionLevel)
				|| settings.capabilities!=null && settings.capabilities.canChooseCityPrecision);
	}
	/** A full service reset is distinct from legacy location withdrawal. */
	public static boolean canStopService(Settings settings){
		return settings!=null && settings.capabilities!=null && settings.capabilities.canStopService;
	}
	public static boolean canPublishDeviceLocation(Settings settings){
		return settings!=null && consentAccepted(settings.consent) && settings.babyVerified && settings.visibilityConfirmed
				&& ("public".equals(settings.visibility) || "friends".equals(settings.visibility)) && "device".equals(settings.locationMode);
	}

	public static class Consent{
		public boolean accepted;
		/** version is required/current; accepted_version is separately returned by the v2 API. */
		public String version, acceptedVersion, acceptedAt;
	}

	public static class Region{
		public String id, name;
	}

	public static class Point{
		public double lat, lng;
		public Region region;
		public String precisionLevel, locationMode, id;
		public boolean anonymous;
		public Account account;
	}

	public static class Group{
		public String key;
		public double lat, lng;
		public int count;
		public boolean exact;
	}

	public static class Account{
		public String id, username, displayName, avatar;
	}

	@JsonAdapter(SettingsAdapter.class)
	public static class Capabilities{
		public boolean canChooseVisibility, canChooseCityPrecision, canStopService;
		/** Zero is the local default for an absent capability, never an accepted wire version. */
		@SerializedName("map_sync") public int mapSync;
		@SerializedName("map_features") public int mapFeatures;
	}

	@JsonAdapter(SettingsAdapter.class)
	public static class Settings extends BaseModel{
		public Consent consent;
		public Capabilities capabilities;
		public boolean visibilityConfirmed;
		public String visibility, precisionLevel, locationMode;
		public int fuzzRadiusM;
		public long settingsVersion;
		public boolean anonymous, autoRefresh, active, canViewNationwide, canChooseLocation, babyVerified;
		public String mapScope;
		public Region currentRegion;
		/** Stop responses explicitly return no remaining map point. */
		public Point point;
		// Only the wire adapter can attest to an explicit reset, not Gson's false/null defaults.
		private transient long verifiedStopVersion;
		public boolean confirmsServiceStop(){
			return verifiedStopVersion>0 && settingsVersion==verifiedStopVersion && canStopService(this)
					&& consent!=null && CONSENT_VERSION.equals(consent.version) && !consent.accepted
					&& consent.acceptedVersion==null && consent.acceptedAt==null
					&& "hidden".equals(visibility) && !visibilityConfirmed && !active && point==null;
		}
		@Override public void postprocess() throws ObjectValidationException{
			super.postprocess();
			if(consent==null || !validVisibility(visibility) || !validPrecision(precisionLevel)
					|| !validLocationMode(locationMode) || fuzzRadiusM<200 || fuzzRadiusM>20_000)
				throw new ObjectValidationException("地图设置无效");
			if(capabilities==null) return;
			if(capabilities.mapFeatures!=0 && (capabilities.mapFeatures!=1 || capabilities.mapSync!=1)) throw Wire.invalid();
			if(capabilities.mapSync==0) return;
			if(capabilities.mapSync!=1 || settingsVersion<=0 || !"nationwide".equals(mapScope)
					|| !CONSENT_VERSION.equals(consent.version) || consent.accepted && !consentAccepted(consent)
					|| canViewNationwide!=babyVerified || !babyVerified && (canChooseLocation || capabilities.canChooseCityPrecision || capabilities.canChooseVisibility)
					|| active!=(point!=null)) throw Wire.invalid();
			// A finer preference cannot recover a more precise location than the stored display point.
			if(active && (accessFor(this)!=Access.READY || "hidden".equals(visibility) || !validCoordinates(point)
					|| !locationMode.equals(point.locationMode) || anonymous!=point.anonymous
					|| !validPrecision(point.precisionLevel) || PRECISIONS.indexOf(point.precisionLevel)<PRECISIONS.indexOf(precisionLevel)))
				throw Wire.invalid();
		}
	}

	private static final List<String> PRECISIONS=List.of("200m","1km","5km","city");
	static boolean validCoordinates(Point p){
		return p!=null && Double.isFinite(p.lat) && Double.isFinite(p.lng) && Math.abs(p.lat)<=90 && Math.abs(p.lng)<=180;
	}

	/** Keep Gson's legacy field binding and serialization. Only an explicit v1 enables the owner snapshot. */
	public static final class SettingsAdapter implements TypeAdapterFactory{
		@Override public <T> TypeAdapter<T> create(Gson gson, TypeToken<T> type){
			TypeAdapter<T> legacy=gson.getDelegateAdapter(this,type);
			return new TypeAdapter<>(){
				@Override @SuppressWarnings("unchecked") public T read(JsonReader in) throws IOException{
					JsonObject data=Wire.read(in);
					try{
						if(type.getRawType()==Capabilities.class){
							syncEnabled(data);
							return legacy.fromJsonTree(data);
						}
						JsonObject caps=data.has("capabilities") && !data.get("capabilities").isJsonNull()
								? Wire.object(data.get("capabilities")) : null;
						T result=caps!=null && syncEnabled(caps) ? (T)negotiated(data,caps) : legacy.fromJsonTree(data);
						if(result instanceof Settings settings && canStopService(settings) && "hidden".equals(settings.visibility))
							settings.verifiedStopVersion=Wire.stopVersion(data);
						return result;
					}catch(RuntimeException malformed){ throw Wire.invalid(); }
				}
				@Override public void write(JsonWriter out, T value) throws IOException{
					if(value instanceof Capabilities c && c.mapFeatures==0){
						JsonObject data=legacy.toJsonTree(value).getAsJsonObject();
						if(c.mapSync==0) data.remove("map_sync");
						data.remove("map_features");
						gson.getAdapter(JsonElement.class).write(out,data);
					}else legacy.write(out,value);
				}
			};
		}

		private static boolean syncEnabled(JsonObject caps) throws ObjectValidationException{
			if(!caps.has("map_sync") && !caps.has("map_features")) return false;
			if(Wire.positive(caps,"map_sync")!=1 || caps.has("map_features") && Wire.positive(caps,"map_features")!=1)
				throw Wire.invalid();
			return true;
		}

		private static Settings negotiated(JsonObject data, JsonObject caps) throws ObjectValidationException{
			if(!"wgs84".equals(Wire.string(data,"coordinate_system"))) throw Wire.invalid();
			Settings result=new Settings();
			result.capabilities=new Capabilities();
			result.capabilities.mapSync=1;
			result.capabilities.mapFeatures=caps.has("map_features") ? 1 : 0;
			result.capabilities.canChooseVisibility=Wire.bool(caps,"can_choose_visibility");
			result.capabilities.canChooseCityPrecision=Wire.bool(caps,"can_choose_city_precision");
			result.capabilities.canStopService=Wire.bool(caps,"can_stop_service");
			JsonObject consent=Wire.object(data.get("consent"));
			result.consent=new Consent();
			result.consent.version=Wire.string(consent,"version");
			result.consent.accepted=Wire.bool(consent,"accepted");
			result.consent.acceptedVersion=Wire.nullableString(consent,"accepted_version");
			if(!result.consent.version.equals(Wire.string(consent,"required_version"))) throw Wire.invalid();
			result.consent.acceptedAt=Wire.nullableString(consent,"accepted_at");
			if(result.consent.accepted && (result.consent.acceptedAt==null || result.consent.acceptedAt.isBlank())) throw Wire.invalid();
			result.settingsVersion=Wire.positive(data,"settings_version");
			result.babyVerified=Wire.bool(data,"baby_verified");
			result.canViewNationwide=Wire.bool(data,"can_view_nationwide");
			result.canChooseLocation=Wire.bool(data,"can_choose_location");
			result.mapScope=Wire.string(data,"map_scope");
			result.visibility=Wire.string(data,"visibility");
			result.visibilityConfirmed=Wire.bool(data,"visibility_confirmed");
			result.anonymous=Wire.bool(data,"anonymous");
			result.autoRefresh=Wire.bool(data,"auto_refresh");
			result.locationMode=Wire.string(data,"location_mode");
			result.precisionLevel=Wire.string(data,"precision_level");
			long fuzz=Wire.positive(data,"fuzz_radius_m");
			if(fuzz>20_000) throw Wire.invalid();
			result.fuzzRadiusM=(int)fuzz;
			if(data.has("current_region") && !data.get("current_region").isJsonNull()) result.currentRegion=region(data.get("current_region"));
			result.active=Wire.bool(data,"active");
			// Null means no point; an absent member must never authorize first-time device publication.
			if(!data.has("point")) throw Wire.invalid();
			if(!data.get("point").isJsonNull()){
				JsonObject point=Wire.object(data.get("point"));
				Wire.exact(point,"lat","lng","precision_level","anonymous","location_mode","region");
				result.point=Wire.point(point);
				result.point.locationMode=Wire.string(point,"location_mode");
				result.point.region=region(point.get("region"));
			}
			result.postprocess();
			return result;
		}

		private static Region region(JsonElement element) throws ObjectValidationException{
			JsonObject data=Wire.object(element);
			Wire.exact(data,"id","name");
			Region region=new Region();
			region.id=Wire.string(data,"id");
			if(region.id.isBlank()) throw Wire.invalid();
			region.name=Wire.nullableString(data,"name");
			return region;
		}
	}

	@JsonAdapter(value=PresenceAdapter.class, nullSafe=false)
	public static class Presence extends BaseModel{
		public String coordinateSystem;
		public boolean active;
		public long settingsVersion;
		public Point point;
		public String expiresAt, mapScope;
		public Region currentRegion;
		public boolean canViewNationwide, canChooseLocation;
		@Override public void postprocess() throws ObjectValidationException{
			if(active!=(point!=null) || active && (!validCoordinates(point) || !validPrecision(point.precisionLevel)))
				throw new ObjectValidationException("地图位置状态无效");
		}
	}

	/** Only an explicit inactive snapshot can authorize a first device publication on a legacy server. */
	public static final class PresenceAdapter implements TypeAdapterFactory{
		@Override public <T> TypeAdapter<T> create(Gson gson, TypeToken<T> type){
			TypeAdapter<T> legacy=gson.getDelegateAdapter(this,type);
			return new TypeAdapter<>(){
				@Override public T read(JsonReader in) throws IOException{
					JsonObject data=Wire.read(in);
					boolean active=Wire.bool(data,"active");
					if(!data.has("point") || active==data.get("point").isJsonNull()) throw Wire.invalid();
					if(active){
						JsonObject point=Wire.object(data.get("point"));
						Wire.coordinate(point,"lat",-90,90);
						Wire.coordinate(point,"lng",-180,180);
						if(!validPrecision(Wire.string(point,"precision_level"))) throw Wire.invalid();
					}
					try{ return legacy.fromJsonTree(data); }
					catch(RuntimeException malformed){ throw Wire.invalid(); }
				}
				@Override public void write(JsonWriter out, T value) throws IOException{ legacy.write(out,value); }
			};
		}
	}

	public static class PresenceList extends BaseModel{
		public String coordinateSystem, scope, nextCursor;
		public Region region;
		public List<Point> points;
		public List<Object> clusters;
		@Override public void postprocess() throws ObjectValidationException{
			if(!"city".equals(scope) && !"nationwide".equals(scope) || points==null || clusters==null)
				throw new ObjectValidationException("地图位置列表无效");
			for(Point point:points) if(point==null || !Double.isFinite(point.lat) || !Double.isFinite(point.lng))
				throw new ObjectValidationException("地图位置点无效");
		}
	}

	/** Gson normally coerces primitives and discards duplicate keys. Check the actual token stream first. */
	static final class Wire{
		private Wire(){}
		// The controller logs parse exception messages, even for sensitive requests. Never echo input here.
		static ObjectValidationException invalid(){ return new ObjectValidationException("地图响应格式无效"); }

		static JsonObject read(JsonReader in) throws IOException{
			boolean lenient=in.isLenient();
			in.setLenient(false);
			try{
				return object(readValue(in,0));
			}catch(IOException | RuntimeException malformed){ throw invalid(); }
			finally{ in.setLenient(lenient); }
		}
		private static JsonElement readValue(JsonReader in, int depth) throws IOException{
			if(depth>8) throw invalid();
			return switch(in.peek()){
				case BEGIN_OBJECT -> {
					JsonObject result=new JsonObject();
					in.beginObject();
					while(in.hasNext()){
						String name=in.nextName();
						if(result.has(name)) throw invalid();
						result.add(name,readValue(in,depth+1));
					}
					in.endObject();
					yield result;
				}
				case BEGIN_ARRAY -> {
					JsonArray result=new JsonArray();
					in.beginArray();
					while(in.hasNext()) result.add(readValue(in,depth+1));
					in.endArray();
					yield result;
				}
				case NUMBER -> JsonParser.parseReader(in); // Preserve the numeric lexeme (no double rounding of revisions).
				case STRING -> new JsonPrimitive(in.nextString());
				case BOOLEAN -> new JsonPrimitive(in.nextBoolean());
				case NULL -> { in.nextNull(); yield JsonNull.INSTANCE; }
				default -> throw invalid();
			};
		}
		static JsonObject object(JsonElement value) throws ObjectValidationException{
			if(value==null || !value.isJsonObject()) throw invalid();
			return value.getAsJsonObject();
		}
		static JsonArray array(JsonObject object,String key) throws ObjectValidationException{
			JsonElement value=object.get(key);
			if(value==null || !value.isJsonArray()) throw invalid();
			return value.getAsJsonArray();
		}
		static void exact(JsonObject object,String... names) throws ObjectValidationException{
			if(object.size()!=names.length) throw invalid();
			for(String name:names) if(!object.has(name)) throw invalid();
		}
		private static JsonPrimitive primitive(JsonObject object,String key) throws ObjectValidationException{
			JsonElement value=object.get(key);
			if(value==null || !value.isJsonPrimitive()) throw invalid();
			return value.getAsJsonPrimitive();
		}
		static boolean bool(JsonObject object,String key) throws ObjectValidationException{
			JsonPrimitive value=primitive(object,key);
			if(!value.isBoolean()) throw invalid();
			return value.getAsBoolean();
		}
		static String string(JsonObject object,String key) throws ObjectValidationException{
			JsonPrimitive value=primitive(object,key);
			if(!value.isString()) throw invalid();
			return value.getAsString();
		}
		private static boolean explicitNull(JsonObject object,String key){
			return object.has(key) && object.get(key).isJsonNull();
		}
		static String nullableString(JsonObject object,String key) throws ObjectValidationException{
			return explicitNull(object,key) ? null : string(object,key);
		}
		// Legacy settings share this adapter. Missing or coerced reset fields disqualify only a stop acknowledgement.
		static long stopVersion(JsonObject data){
			try{
				JsonObject consent=object(data.get("consent"));
				if(bool(consent,"accepted") || !CONSENT_VERSION.equals(string(consent,"version"))
						|| !CONSENT_VERSION.equals(string(consent,"required_version"))
						|| !explicitNull(consent,"accepted_version") || !explicitNull(consent,"accepted_at")
						|| !"hidden".equals(string(data,"visibility")) || bool(data,"visibility_confirmed") || bool(data,"active")
						|| !explicitNull(data,"point") || !bool(object(data.get("capabilities")),"can_stop_service")) return 0;
				return positive(data,"settings_version");
			}catch(ObjectValidationException notAReset){ return 0; }
		}
		// The server reads a JSON number in JavaScript. A rounded revision must never authorize a different snapshot.
		static boolean positiveSafeInteger(long value){ return value>0 && value<=9_007_199_254_740_991L; }
		static long positive(JsonObject object,String key) throws ObjectValidationException{
			JsonPrimitive value=primitive(object,key);
			if(!value.isNumber() || !value.getAsString().matches("[1-9][0-9]{0,15}")) throw invalid();
			long number=Long.parseLong(value.getAsString());
			if(!positiveSafeInteger(number)) throw invalid();
			return number;
		}
		static double coordinate(JsonObject object,String key,double min,double max) throws ObjectValidationException{
			JsonPrimitive value=primitive(object,key);
			if(!value.isNumber()) throw invalid();
			try{
				BigDecimal coordinate=value.getAsBigDecimal();
				if(coordinate.compareTo(BigDecimal.valueOf(min))<0 || coordinate.compareTo(BigDecimal.valueOf(max))>0) throw invalid();
				return coordinate.doubleValue();
			}catch(NumberFormatException malformed){ throw invalid(); }
		}
		static Point point(JsonObject item) throws ObjectValidationException{
			Point result=new Point();
			result.lat=coordinate(item,"lat",-90,90);
			result.lng=coordinate(item,"lng",-180,180);
			result.precisionLevel=string(item,"precision_level");
			result.anonymous=bool(item,"anonymous");
			return result;
		}
	}

	public static boolean validVisibility(String value){ return "public".equals(value) || "friends".equals(value) || "hidden".equals(value); }
	public static boolean validPrecision(String value){ return "city".equals(value) || "5km".equals(value) || "1km".equals(value) || "200m".equals(value); }
	public static boolean validLocationMode(String value){ return "device".equals(value) || "pinned".equals(value); }
}
