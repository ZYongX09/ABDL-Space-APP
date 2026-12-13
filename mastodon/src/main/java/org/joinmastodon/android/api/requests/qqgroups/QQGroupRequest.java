package org.joinmastodon.android.api.requests.qqgroups;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.annotations.SerializedName;

import org.joinmastodon.android.api.MastodonAPIRequest;
import org.joinmastodon.android.api.MastodonErrorResponse;
import org.joinmastodon.android.api.ObjectValidationException;
import org.joinmastodon.android.api.session.AccountSession;
import org.joinmastodon.android.api.session.AccountSessionManager;
import org.joinmastodon.android.api.session.ContentAccessCoordinator;
import org.joinmastodon.android.model.Token;
import org.joinmastodon.android.qqgroups.QQGroupSource;

import java.io.IOException;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

import me.grishka.appkit.api.ErrorResponse;
import okhttp3.Response;

/** Authenticated directory requests for the local site. An invite URL is data, never a request target. */
public final class QQGroupRequest<T> extends MastodonAPIRequest<T>{
	public static final String GENERAL="general", LOCAL="local";
	public static final String UNDER_100="under100", FROM_100_TO_199="100to199", AT_LEAST_200="200plus";
	private static final String PATH="/qq-groups";
	private static final Pattern ID=Pattern.compile("[A-Za-z0-9_-]{1,128}");
	private static final Pattern GROUP_NUMBER=Pattern.compile("[1-9][0-9]{4,19}");
	private final String expectedId;

	private QQGroupRequest(HttpMethod method, String path, Class<T> result, String expectedId){
		super(method, PATH+path, result);
		this.expectedId=expectedId;
		setTimeout(25_000);
	}

	public static boolean isSupported(AccountSession session){
		return ContentAccessCoordinator.applies(session);
	}

	@Override public QQGroupRequest<T> exec(String accountID){
		AccountSessionManager sessions=AccountSessionManager.getInstance();
		AccountSession session=accountID==null ? null : sessions.tryGetAccount(accountID);
		if(!isSupported(session) || !accountID.equals(sessions.getLastActiveAccountID())
				|| session.token==null || session.token.accessToken==null || session.token.accessToken.isBlank()){
			dispatchError(new MastodonErrorResponse("QQ groups require the active local account", 0, null));
			return this;
		}
		super.exec(accountID);
		return this;
	}

	@Override public QQGroupRequest<T> execNoAuth(String domain){
		throw new UnsupportedOperationException("Use the active local account");
	}

	@Override public QQGroupRequest<T> exec(String domain, Token token){
		throw new UnsupportedOperationException("Use the active local account");
	}

	public static QQGroupRequest<Page> list(String q, String type, String province, String members, String cursor, int limit){
		if(type!=null && !isType(type) || province!=null && QQGroupProvince.name(province)==null
				|| members!=null && !isMemberRange(members)) throw new IllegalArgumentException("Invalid group filter");
		QQGroupRequest<Page> request=new QQGroupRequest<>(HttpMethod.GET, "", Page.class, null);
		request.parameter("q", q==null ? null : q.trim());
		request.parameter("type", type);
		request.parameter("province", province);
		request.parameter("members", members);
		request.parameter("cursor", cursor);
		request.addQueryParameter("limit", Integer.toString(Math.max(1, Math.min(50, limit))));
		return request;
	}

	public static QQGroupRequest<Group> detail(String id){
		return new QQGroupRequest<>(HttpMethod.GET, "/"+requireId(id), Group.class, id);
	}

	public static QQGroupRequest<Group> refresh(String id, long linkRevision, String observation){
		if(linkRevision<=0 || !"available".equals(observation) && !"suspected".equals(observation) && !"unavailable".equals(observation))
			throw new IllegalArgumentException("Invalid group refresh");
		QQGroupRequest<Group> request=new QQGroupRequest<>(HttpMethod.POST, "/"+requireId(id)+"/refresh", Group.class, id);
		JsonObject body=new JsonObject();
		body.addProperty("link_revision", linkRevision);
		body.addProperty("observation", observation);
		request.setRequestBody(body);
		return request;
	}

	public static QQGroupRequest<SubmissionResult> submit(UUID idempotencyKey, SubmissionInput input){
		Objects.requireNonNull(input);
		if(!QQGroupSource.validShareUrl(input.shareUrl()) || !isName(input.name()) || !isGroupNumber(input.groupNumber())
				|| !isType(input.type()) || (LOCAL.equals(input.type()) ? QQGroupProvince.name(input.province())==null : input.province()!=null)
				|| input.memberCount()!=null && (input.memberCount()<0 || input.memberCount()>1_000_000)
				|| input.description()!=null && input.description().length()>1200
				|| input.avatarUrl()!=null && !QQGroupSource.validAvatarUrl(input.avatarUrl())){
			throw new IllegalArgumentException("Invalid group submission");
		}
		QQGroupRequest<SubmissionResult> request=new QQGroupRequest<>(HttpMethod.POST, "/submissions", SubmissionResult.class, null);
		request.addHeader("Idempotency-Key", Objects.requireNonNull(idempotencyKey).toString());
		JsonObject body=new JsonObject();
		body.addProperty("share_url", input.shareUrl());
		body.addProperty("name", input.name());
		body.addProperty("group_number", input.groupNumber());
		body.addProperty("type", input.type());
		body.addProperty("province", input.province());
		body.addProperty("member_count", input.memberCount());
		body.addProperty("description", input.description());
		body.addProperty("avatar_url", input.avatarUrl());
		request.setRequestBody(body);
		return request;
	}

	private void parameter(String key, String value){
		if(value!=null && !value.isBlank()) addQueryParameter(key, value);
	}

	private static String requireId(String id){
		if(!isId(id)) throw new IllegalArgumentException("Invalid group ID");
		return id;
	}

	public static boolean isId(String id){ return id!=null && ID.matcher(id).matches(); }
	public static boolean isName(String name){ return name!=null && !name.isBlank() && name.length()<=120; }
	public static boolean isGroupNumber(String number){ return number!=null && GROUP_NUMBER.matcher(number).matches(); }
	public static boolean isType(String type){ return GENERAL.equals(type) || LOCAL.equals(type); }
	public static boolean isMemberRange(String range){ return UNDER_100.equals(range) || FROM_100_TO_199.equals(range) || AT_LEAST_200.equals(range); }

	@Override public boolean isSensitiveRequest(){ return true; }
	@Override public int responseByteLimit(){ return 512*1024; }

	@Override public void validateAndPostprocessResponse(T result, Response response) throws IOException{
		super.validateAndPostprocessResponse(result, response);
		if(result instanceof Group group){
			if(!validGroup(group) || !expectedId.equals(group.id)) throw new ObjectValidationException("Invalid QQ group");
		}else if(result instanceof Page page){
			if(page.items==null || page.total==null || page.total<0 || page.total<page.items.size()
					|| page.items.size()>50 || page.items.stream().anyMatch(group->!validGroup(group)))
				throw new ObjectValidationException("Invalid QQ group results");
		}else if(result instanceof SubmissionResult submission){
			if(!isId(submission.id) || !"pending".equals(submission.state) || submission.version<1)
				throw new ObjectValidationException("Unconfirmed QQ group submission");
		}
	}

	private static boolean validGroup(Group group){ return group!=null && isId(group.id) && isName(group.name); }

	@Override public ErrorResponse deserializeError(JsonObject body, int status){
		JsonElement code=body==null ? null : body.get("code");
		if(status==410 && code!=null && code.isJsonPrimitive() && code.getAsJsonPrimitive().isString()
				&& "qq_group_removed".equals(code.getAsString())) return new GroupRemovedError();
		return null;
	}

	public static boolean isRemoved(ErrorResponse error){ return error instanceof GroupRemovedError; }

	public static final class GroupRemovedError extends MastodonErrorResponse{
		private GroupRemovedError(){ super("qq_group_removed", 410, null); }
	}

	public record SubmissionInput(String shareUrl, String name, String groupNumber, String type, String province,
			Integer memberCount, String description, String avatarUrl){}

	public static final class Group{
		@SerializedName("id") public String id;
		@SerializedName("name") public String name;
		@SerializedName("group_number") public String group_number;
		@SerializedName("type") public String type;
		@SerializedName("province") public String province;
		@SerializedName("member_count") public Integer member_count;
		@SerializedName("description") public String description;
		@SerializedName("avatar_url") public String avatar_url;
		@SerializedName("share_url") public String share_url;
		@SerializedName("link_revision") public long link_revision;
	}

	public static final class Page{
		@SerializedName("items") public List<Group> items;
		@SerializedName("next_cursor") public String next_cursor;
		@SerializedName("total") public Integer total;
	}

	public static final class SubmissionResult{
		@SerializedName("id") public String id;
		@SerializedName("state") public String state;
		@SerializedName("version") public long version;
	}
}
