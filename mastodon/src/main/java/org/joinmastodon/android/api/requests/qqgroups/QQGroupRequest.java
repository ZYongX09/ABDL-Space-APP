package org.joinmastodon.android.api.requests.qqgroups;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.TypeAdapter;
import com.google.gson.annotations.JsonAdapter;
import com.google.gson.annotations.SerializedName;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import com.google.gson.stream.JsonWriter;

import org.joinmastodon.android.api.JsonObjectRequestBody;
import org.joinmastodon.android.api.MastodonAPIRequest;
import org.joinmastodon.android.api.MastodonErrorResponse;
import org.joinmastodon.android.api.ObjectValidationException;
import org.joinmastodon.android.api.session.AccountSession;
import org.joinmastodon.android.api.session.AccountSessionManager;
import org.joinmastodon.android.api.session.ContentAccessCoordinator;
import org.joinmastodon.android.model.Token;
import org.joinmastodon.android.qqgroups.QQGroupSource;

import java.io.IOException;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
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
	private static final Pattern DETAIL_ID=Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-[1-8][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}",Pattern.CASE_INSENSITIVE);
	private static final Pattern GROUP_NUMBER=Pattern.compile("[1-9][0-9]{4,19}");
	private static final Set<String> OBSERVATION_KEYS=Set.of("name","member_count","description","avatar_url","level","tags","created_on","distribution","assets");
	private final String expectedId;
	private long expectedRevision;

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

	@Override public QQGroupRequest<T> execNoAuth(String domain){ throw new UnsupportedOperationException("Use the active local account"); }
	@Override public QQGroupRequest<T> exec(String domain, Token token){ throw new UnsupportedOperationException("Use the active local account"); }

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

	public static QQGroupRequest<Invite> invite(String id){
		if(!isDetailId(id)) throw new IllegalArgumentException("Invalid group ID");
		String normalized=id.toLowerCase(Locale.ROOT);
		return new QQGroupRequest<>(HttpMethod.GET,"/"+normalized+"/invite",Invite.class,normalized);
	}

	public static QQGroupRequest<Receipt> observe(Invite invite,JsonObject observation) throws IOException{
		if(!invite.canReport() || !OBSERVATION_KEYS.containsAll(observation.keySet()) || !observation.has("name"))
			throw new IllegalArgumentException("Invalid device observation");
		var request=new QQGroupRequest<>(HttpMethod.POST,"/"+invite.id+"/observations",Receipt.class,invite.id);
		request.expectedRevision=invite.revision;
		JsonObject body=observation.deepCopy();
		body.addProperty("group_number",invite.number);
		body.addProperty("link_revision",invite.revision);
		body.addProperty("observation_ticket",invite.ticket);
		var encoded=new JsonObjectRequestBody(body){
			@Override public boolean isOneShot(){ return true; }
		};
		if(encoded.contentLength()>12*1024) throw new IOException("Device observation too large");
		request.setRequestBody(encoded);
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

	public static boolean isDetailId(String id){ return id!=null && DETAIL_ID.matcher(id).matches(); }
	public static boolean isId(String id){ return id!=null && ID.matcher(id).matches(); }
	public static boolean isName(String name){ return name!=null && !name.isBlank() && name.length()<=120; }
	public static boolean isGroupNumber(String number){ return number!=null && GROUP_NUMBER.matcher(number).matches(); }
	public static boolean isType(String type){ return GENERAL.equals(type) || LOCAL.equals(type); }
	public static boolean isMemberRange(String range){ return UNDER_100.equals(range) || FROM_100_TO_199.equals(range) || AT_LEAST_200.equals(range); }

	@Override public boolean isSensitiveRequest(){ return true; }
	@Override public int responseByteLimit(){ return expectedId==null ? 512*1024 : 12*1024; }

	@Override public void validateAndPostprocessResponse(T result, Response response) throws IOException{
		super.validateAndPostprocessResponse(result, response);
		if(result instanceof Invite invite){
			if(response.code()!=200 || !invite.id.equals(expectedId)) throw invalidDetail();
		}else if(result instanceof Receipt receipt){
			if(response.code()!=200 || !expectedId.equals(receipt.id) || expectedRevision!=receipt.revision
					|| !("recorded".equals(receipt.sync) || "superseded".equals(receipt.sync))) throw invalidDetail();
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
		if(expectedId==null) return null;
		JsonElement code=body==null ? null : body.get("code");
		if(code==null || !code.isJsonPrimitive() || !code.getAsJsonPrimitive().isString()) return null;
		return switch(code.getAsString()){
			case "qq_group_removed" -> status==410 ? new DetailError(code.getAsString(),status) : null;
			case "qq_group_version_conflict" -> status==409 ? new DetailError(code.getAsString(),status) : null;
			case "qq_group_observation_ticket_invalid" -> status==403 && expectedRevision>0 ? new DetailError(code.getAsString(),status) : null;
			default -> null;
		};
	}

	public static boolean isRemoved(ErrorResponse error){ return error instanceof DetailError detail && detail.httpStatus==410; }
	public static boolean isVersionConflict(ErrorResponse error){ return error instanceof DetailError detail && detail.httpStatus==409; }
	public static boolean isObservationTicketInvalid(ErrorResponse error){ return error instanceof DetailError detail && detail.httpStatus==403; }

	private static final class DetailError extends MastodonErrorResponse{
		private DetailError(String code,int status){ super(code,status,null); }
	}

	@JsonAdapter(InviteAdapter.class)
	public static final class Invite{
		public final String id,number,url;
		public final long revision;
		private final String ticket;

		private Invite(String id,String number,String url,long revision,String ticket){
			this.id=id;
			this.number=number;
			this.url=url;
			this.revision=revision;
			this.ticket=ticket;
		}
		public boolean canReport(){ return ticket!=null; }
	}

	/** The device receives only a locator, never a fallback copy of the QQ profile. */
	public static final class InviteAdapter extends TypeAdapter<Invite>{
		@Override public Invite read(JsonReader in) throws IOException{
			if(in.peek()!=JsonToken.BEGIN_OBJECT) throw invalidDetail();
			String id=null,number=null,url=null,ticket=null;
			long revision=0;
			Set<String> seen=new HashSet<>();
			in.beginObject();
			while(in.hasNext()){
				String key=in.nextName();
				if(!seen.add(key)) throw invalidDetail();
				switch(key){
					case "id" -> id=readString(in);
					case "group_number" -> number=readString(in);
					case "share_url" -> url=readString(in);
					case "link_revision" -> revision=readRevision(in);
					case "observation_ticket" -> {
						if(in.peek()==JsonToken.NULL) in.nextNull();
						else ticket=readString(in);
					}
					default -> throw invalidDetail();
				}
			}
			in.endObject();
			if(seen.size()!=5 || !isDetailId(id) || !isGroupNumber(number) || !QQGroupSource.validShareUrl(url)
					|| ticket!=null && !ticket.matches("[\\x21-\\x7e]{1,512}")) throw invalidDetail();
			return new Invite(id,number,url,revision,ticket);
		}

		@Override public void write(JsonWriter out,Invite invite) throws IOException{ throw invalidDetail(); }
	}

	private static String readString(JsonReader in) throws IOException{
		if(in.peek()!=JsonToken.STRING) throw invalidDetail();
		return in.nextString();
	}

	private static long readRevision(JsonReader in) throws IOException{
		if(in.peek()!=JsonToken.NUMBER) throw invalidDetail();
		String value=in.nextString();
		if(!value.matches("[1-9][0-9]{0,15}")) throw invalidDetail();
		long revision=Long.parseLong(value);
		if(revision>9_007_199_254_740_991L) throw invalidDetail();
		return revision;
	}

	private static ObjectValidationException invalidDetail(){ return new ObjectValidationException("Invalid QQ detail response"); }

	@JsonAdapter(ReceiptAdapter.class)
	public static final class Receipt{
		private final String id,sync;
		private final long revision;

		private Receipt(String id,long revision,String sync){
			this.id=id;
			this.revision=revision;
			this.sync=sync;
		}
		public boolean wasRecorded(){ return "recorded".equals(sync); }
	}

	public static final class ReceiptAdapter extends TypeAdapter<Receipt>{
		@Override public Receipt read(JsonReader in) throws IOException{
			if(in.peek()!=JsonToken.BEGIN_OBJECT) throw invalidDetail();
			String id=null,sync=null;
			long revision=0;
			Set<String> seen=new HashSet<>();
			in.beginObject();
			while(in.hasNext()){
				String key=in.nextName();
				if(!seen.add(key)) throw invalidDetail();
				switch(key){
					case "id" -> id=readString(in);
					case "link_revision" -> revision=readRevision(in);
					case "sync" -> sync=readString(in);
					default -> throw invalidDetail();
				}
			}
			in.endObject();
			if(seen.size()!=3) throw invalidDetail();
			return new Receipt(id,revision,sync);
		}

		@Override public void write(JsonWriter out,Receipt receipt) throws IOException{ throw invalidDetail(); }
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
