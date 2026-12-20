package org.joinmastodon.android.api.requests.map;

import com.google.gson.JsonObject;
import org.joinmastodon.android.api.MastodonAPIRequest;
import org.joinmastodon.android.api.MastodonErrorResponse;
import org.joinmastodon.android.api.ObjectValidationException;
import org.joinmastodon.android.model.map.MapModels;
import org.joinmastodon.android.model.map.MapSync;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

import me.grishka.appkit.api.ErrorResponse;
import okhttp3.Response;

/** Shared sensitive request behavior for map presence and city entitlement checks. */
public final class MapRequest<T> extends MastodonAPIRequest<T>{
    private MapRequest(HttpMethod method, String path, Class<T> type, Object body){
        super(method, "/map"+path, type);
        if(body!=null) setRequestBody(body);
        setTimeout(20_000);
    }
    private boolean strictResponse, safetyWithdrawal;
    private Predicate<T> matchesRequest;

    /** Only the three dedicated, non-publishing withdrawal actions may bypass the local content gate. */
    public boolean isSafetyWithdrawal(){ return safetyWithdrawal; }

    private MapRequest<T> negotiate(boolean enhanced){
        strictResponse=true;
        addHeader("X-Map-Sync", "1");
        if(enhanced) addHeader("X-Map-Features", "1");
        return this;
    }
    public static MapRequest<MapModels.Settings> settings(){ return new MapRequest<>(HttpMethod.GET, "/settings", MapModels.Settings.class, null); }
    public static MapRequest<MapModels.Settings> negotiatedSettings(){ return settings().negotiate(true); }
    public static MapRequest<MapModels.Settings> updateSettings(Map<String,Object> body){
        Map<String,Object> snapshot=new LinkedHashMap<>(body);
        var request=new MapRequest<>(HttpMethod.PUT, "/settings", MapModels.Settings.class, snapshot).negotiate(true);
        request.safetyWithdrawal=snapshot.size()==1 && "hidden".equals(snapshot.get("visibility"));
        return request;
    }
    public static MapRequest<MapSync.Reply> sync(String intent, long settingsVersion, List<MapSync.TileRequest> tiles, String cursor){
        return sync(intent, settingsVersion, tiles, cursor, false);
    }
    public static MapRequest<MapSync.Reply> sync(String intent, long settingsVersion, List<MapSync.TileRequest> tiles, String cursor, boolean enhanced){
        // The encoded body and response check must use the same snapshot, even if the caller reuses its list.
        if(tiles==null || tiles.size()>MapSync.MAX_TILES) throw new IllegalArgumentException("Invalid map tiles");
        List<MapSync.TileRequest> requested=new ArrayList<>(tiles);
        JsonObject body=MapSync.requestBody(intent, settingsVersion, requested, cursor, enhanced);
        var request=new MapRequest<>(HttpMethod.POST, "/sync", MapSync.Reply.class, body).negotiate(enhanced);
        request.matchesRequest=reply->reply.matches(intent, settingsVersion, requested, enhanced)
                && (cursor==null || !cursor.equals(reply.tiles.get(0).nextCursor));
        return request;
    }
    @Override public int responseByteLimit(){ return strictResponse ? 128*1024 : super.responseByteLimit(); }
    @Override public void validateAndPostprocessResponse(T result, Response response) throws IOException{
        super.validateAndPostprocessResponse(result, response);
        if(strictResponse && response!=null && (response.code()!=200 || response.cacheResponse()!=null || response.priorResponse()!=null)
                || matchesRequest!=null && !matchesRequest.test(result))
            throw new ObjectValidationException("地图响应与请求不符");
    }
    public static MapRequest<MapModels.Settings> stopService(){
        var request=new MapRequest<>(HttpMethod.POST, "/service/stop", MapModels.Settings.class, Map.of());
        request.safetyWithdrawal=true;
        request.strictResponse=true;
        request.matchesRequest=MapModels.Settings::confirmsServiceStop;
        return request;
    }
    public static MapRequest<MapModels.Presence> mine(){ return new MapRequest<>(HttpMethod.GET, "/presence/me", MapModels.Presence.class, null); }
    public static MapRequest<MapModels.Presence> updatePresence(Map<String,Object> body){ return new MapRequest<>(HttpMethod.PUT, "/presence", MapModels.Presence.class, body); }
    public static MapRequest<MapModels.PresenceList> list(double minLat, double minLng, double maxLat, double maxLng, double centerLat, double centerLng, String regionId, int zoom, int limit){
        MapRequest<MapModels.PresenceList> request=new MapRequest<>(HttpMethod.GET, "/presence", MapModels.PresenceList.class, null);
        request.addQueryParameter("min_lat", Double.toString(minLat));
        request.addQueryParameter("min_lng", Double.toString(minLng));
        request.addQueryParameter("max_lat", Double.toString(maxLat));
        request.addQueryParameter("max_lng", Double.toString(maxLng));
        request.addQueryParameter("center_lat", Double.toString(centerLat));
        request.addQueryParameter("center_lng", Double.toString(centerLng));
        if(regionId!=null) request.addQueryParameter("region_id", regionId);
        request.addQueryParameter("zoom", Integer.toString(zoom));
        request.addQueryParameter("limit", Integer.toString(limit));
        return request;
    }
    public static MapRequest<Void> delete(){
        MapRequest<Void> request=new MapRequest<>(HttpMethod.DELETE, "/presence", Void.class, null);
        request.safetyWithdrawal=true;
        request.setSkipValidation();
        return request;
    }
    @Override public boolean isSensitiveRequest(){ return true; }
    @Override public ErrorResponse deserializeError(JsonObject body, int status){ return new MapErrorResponse(body, status); }
    public static final class MapErrorResponse extends MastodonErrorResponse{
        public final String code;
        public MapErrorResponse(JsonObject body, int status){
            super(read(body,"error","地图请求失败"), status, null);
            code=read(body,"code","unknown");
        }
        private static String read(JsonObject body, String key, String fallback){
            var value=body==null ? null : body.get(key);
            return value!=null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isString() ? value.getAsString() : fallback;
        }
    }
}
