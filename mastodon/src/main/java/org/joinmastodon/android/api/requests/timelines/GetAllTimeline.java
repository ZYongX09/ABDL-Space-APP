package org.joinmastodon.android.api.requests.timelines;

import android.net.Uri;
import android.text.TextUtils;

import com.google.gson.JsonObject;
import com.google.gson.reflect.TypeToken;

import org.joinmastodon.android.api.MastodonAPIRequest;
import org.joinmastodon.android.api.MastodonErrorResponse;
import org.joinmastodon.android.model.Status;

import java.io.IOException;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import okhttp3.Response;

public class GetAllTimeline extends MastodonAPIRequest<List<Status>>{
	public enum NBWSource{ NORMAL, DEGRADED, DISABLED }
	public static final class CursorResetError extends MastodonErrorResponse{
		public CursorResetError(){ super("NBW timeline cursor expired",409,null); }
	}
	private static final Pattern NEXT_LINK_PATTERN=Pattern.compile("<([^>]+)>;\\s*rel=\\\"next\\\"");
	private String nextMaxID;
	private volatile NBWSource nbwSource=NBWSource.NORMAL;
	private volatile boolean reset;

	public GetAllTimeline(String maxID, int limit){
		super(HttpMethod.GET, "/timelines/all", new TypeToken<>(){});
		if(!TextUtils.isEmpty(maxID))
			addQueryParameter("max_id", maxID);
		if(limit>0)
			addQueryParameter("limit", limit+"");
		removeUnsupportedItems=true;
	}

	@Override protected void captureResponseHeaders(Response response){
		if(!isDirectFirstPartyResponse(response)) return;
		String policy=response.header("X-ABDL-NBW-Policy");
		if(response.isSuccessful() && "local-only".equals(policy)) nbwSource=NBWSource.DISABLED;
		else if((response.isSuccessful() || response.code()==503)
				&& ("unavailable".equals(policy) || "nbw".equals(response.header("X-ABDL-Timeline-Degraded")))) nbwSource=NBWSource.DEGRADED;
		reset=response.code()==409 && "nbw".equals(response.header("X-ABDL-Timeline-Reset"));
	}

	@Override
	public void validateAndPostprocessResponse(List<Status> response, Response httpResponse) throws IOException{
		super.validateAndPostprocessResponse(response, httpResponse);
		String link=httpResponse.header("Link");
		if(link==null) return;
		Matcher matcher=NEXT_LINK_PATTERN.matcher(link);
		if(matcher.find())
			nextMaxID=Uri.parse(matcher.group(1)).getQueryParameter("max_id");
	}

	@Override public MastodonErrorResponse deserializeError(JsonObject body,int status){
		if(reset && status==409 && body!=null && body.has("code") && body.get("code").isJsonPrimitive()
				&& "NBW_FEED_CURSOR_RESET".equals(body.get("code").getAsString())) return new CursorResetError();
		return null;
	}

	public String getNextMaxID(){ return nextMaxID; }
	public NBWSource getNBWSource(){ return nbwSource; }
}
