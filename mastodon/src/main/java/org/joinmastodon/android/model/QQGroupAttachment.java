package org.joinmastodon.android.model;

import androidx.annotation.Nullable;

import com.google.gson.JsonDeserializationContext;
import com.google.gson.JsonDeserializer;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.annotations.JsonAdapter;
import com.google.gson.annotations.SerializedName;

import org.joinmastodon.android.qqgroups.QQGroupSource;

import java.lang.reflect.Type;
import java.math.BigDecimal;
import java.net.URI;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/** The post's public display projection, not group detail or an invitation. */
@JsonAdapter(QQGroupAttachment.Deserializer.class)
public final class QQGroupAttachment{
	public static final String FALLBACK="【QQ群聊】本渠道暂不支持此功能，请使用最新版 ABDL Space 安卓 APP 查看";
	public static final String REMOVED_NOTICE="此群聊疑似已被封禁";
	private static final Pattern ID=Pattern.compile("[A-Za-z0-9_-]{1,64}");
	private static final Pattern GROUP_NUMBER=Pattern.compile("[1-9][0-9]{4,19}");
	private static final Set<String> PROVINCES=Set.of("11","12","13","14","15","21","22","23","31","32","33","34","35","36","37",
			"41","42","43","44","45","46","50","51","52","53","54","61","62","63","64","65","71","81","82");

	@SerializedName("schema_version") public final int schemaVersion=1;
	public final String state;
	@Nullable public final String id, name;
	@SerializedName("group_number") @Nullable public final String groupNumber;
	@Nullable public final String type, province;
	@SerializedName("member_count") @Nullable public final Integer memberCount;
	@Nullable public final String description;
	@SerializedName("avatar_url") @Nullable public final String avatarUrl;

	private QQGroupAttachment(String state, @Nullable String id, @Nullable String name, @Nullable String groupNumber,
			@Nullable String type, @Nullable String province, @Nullable Integer memberCount, @Nullable String description, @Nullable String avatarUrl){
		this.state=state;
		this.id=id;
		this.name=name;
		this.groupNumber=groupNumber;
		this.type=type;
		this.province=province;
		this.memberCount=memberCount;
		this.description=description;
		this.avatarUrl=avatarUrl;
	}

	public boolean isRemoved(){ return "removed".equals(state); }

	/** The caller must already have a supported typed attachment. Never infer the type from text. */
	@Nullable public String contentWithoutFallback(@Nullable String content){
		if(isRemoved()) return "";
		if(content==null) return null;
		String html="<p>"+FALLBACK+"</p>";
		if(content.endsWith(html)) return content.substring(0, content.length()-html.length());
		String plain="\n\n"+FALLBACK;
		if(content.endsWith(plain)) return content.substring(0, content.length()-plain.length());
		return content.equals(FALLBACK) ? "" : content;
	}

	@Override public boolean equals(Object other){
		return other instanceof QQGroupAttachment value && state.equals(value.state) && Objects.equals(id,value.id)
				&& Objects.equals(name,value.name) && Objects.equals(groupNumber,value.groupNumber) && Objects.equals(type,value.type)
				&& Objects.equals(province,value.province) && Objects.equals(memberCount,value.memberCount)
				&& Objects.equals(description,value.description) && Objects.equals(avatarUrl,value.avatarUrl);
	}

	@Override public int hashCode(){ return Objects.hash(state,id,name,groupNumber,type,province,memberCount,description,avatarUrl); }

	/** Keep invalid optional projections from dropping the enclosing post, quote, boost or list. */
	public static final class Deserializer implements JsonDeserializer<QQGroupAttachment>{
		@Override public QQGroupAttachment deserialize(JsonElement value, Type ignored, JsonDeserializationContext context){
			try{
				if(value==null || !value.isJsonObject()) return null;
				JsonObject object=value.getAsJsonObject();
				BigDecimal version=number(object,"schema_version");
				if(version==null || version.compareTo(BigDecimal.ONE)!=0) return null;
				String state=string(object,"state");
				// A withdrawal never retains stale metadata, even if it was echoed by the server/cache.
				if("removed".equals(state)) return new QQGroupAttachment(state,null,null,null,null,null,null,null,null);
				if(!"available".equals(state)) return null;
				String id=string(object,"id"), groupNumber=string(object,"group_number"), name=string(object,"name");
				if(id==null || !ID.matcher(id).matches() || groupNumber==null || !GROUP_NUMBER.matcher(groupNumber).matches()
						|| !validText(name,120) || name.isBlank()) return null;
				String type=string(object,"type"), province=string(object,"province"), description=string(object,"description");
				if(!"general".equals(type) && !"local".equals(type) || province!=null && !PROVINCES.contains(province)
						|| description!=null && !validText(description,1200)) return null;
				BigDecimal count=number(object,"member_count");
				if(count!=null && (count.signum()<0 || count.compareTo(BigDecimal.valueOf(1_000_000))>0
						|| count.stripTrailingZeros().scale()>0)) return null;
				String avatar=string(object,"avatar_url");
				if(!validAvatar(avatar,groupNumber)) avatar=null;
				return new QQGroupAttachment(state,id,name,groupNumber,type,province,count==null ? null : count.intValueExact(),description,avatar);
			}catch(RuntimeException malformedOptional){ return null; }
		}

		private static boolean validText(@Nullable String text, int maximum){
			return text!=null && text.length()<=maximum && text.indexOf('\0')<0;
		}
		private static boolean validAvatar(@Nullable String url, String groupNumber){
			return url!=null && QQGroupSource.validAvatarUrl(url)
					&& URI.create(url).getRawPath().startsWith("/gh/"+groupNumber+"/");
		}
		@Nullable private static String string(JsonObject object, String key){
			JsonElement value=object.get(key);
			if(value==null || value.isJsonNull()) return null;
			if(!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) throw new IllegalArgumentException(key);
			return value.getAsString();
		}
		@Nullable private static BigDecimal number(JsonObject object, String key){
			JsonElement value=object.get(key);
			if(value==null || value.isJsonNull()) return null;
			if(!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) throw new IllegalArgumentException(key);
			return value.getAsBigDecimal();
		}
	}
}
