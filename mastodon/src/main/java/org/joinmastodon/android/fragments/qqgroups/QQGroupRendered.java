package org.joinmastodon.android.fragments.qqgroups;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import org.joinmastodon.android.api.requests.qqgroups.QQGroupRequest;
import org.joinmastodon.android.qqgroups.QQGroupSource;

import java.text.Normalizer;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import okhttp3.HttpUrl;

/** One untrusted, public DOM observation, never a substitute for an approved group identity. */
record QQGroupRendered(String name,String number,Integer memberCount,String description,String avatarUrl,String coverUrl,
		String level,List<String> tags,String createdOn,List<QQGroupRendered.Stat> distribution,List<String> assets){
	record Stat(String kind,String label,String text){}

	private static final Pattern UNSAFE=Pattern.compile("[\\p{Cc}\\p{Cs}&&[^\\t\\n]]|[\\u061c\\u200e\\u200f\\u202a-\\u202e\\u2066-\\u2069\\ufffd]");
	private static final Pattern VISIBLE_INK=Pattern.compile("[^\\s\\p{Z}\\p{Cf}]");
	private static final Pattern LINK=Pattern.compile("(?i)(?:[a-z][a-z0-9+.-]*://|www\\.|(?:data|blob|javascript|file):|(?:authkey|authsig|busi_data|data|access_token|cookie)[\\s\\p{Z}]*=)[^\\s\\p{Z}，。；、<>]*");
	private static final Pattern MARKUP=Pattern.compile("(?i)<[\\s\\p{Z}]*[/!?a-z]|&(?:lt|#0*60|#x0*3c);|\\b__NUXT(?:_DATA)?__\\b|(?:\\{|\\[|,)\\s*\"(?:[^\"\\\\]|\\\\.)*\"\\s*:");
	// Match the Worker’s transport exclusions without removing plain hosts from native text.
	private static final Pattern UPLOAD_PRIVATE=Pattern.compile("(?i)(?:[a-z][a-z0-9+.-]*://|//[^\\s/]|(?:data|blob|javascript|file|mailto|tel|intent|mqqapi|mqq):|\\b(?:authkey|authsig|busi_data|data|access_token|refresh_token|observation_ticket|authorization|(?:set-)?cookie)[\\s\\p{Z}]*[:=])");
	private static final Pattern UPLOAD_HOST=Pattern.compile("(?i)(?:www\\.|(?:[a-z0-9-]{1,63}\\.)+[a-z]{2,63}(?![a-z0-9-]))[^\\s\\p{Z}，。；、<>]*");
	private static final Pattern INVISIBLE=Pattern.compile("\\p{Cf}");
	private static final Pattern ESCAPE=Pattern.compile("(?i)%([2-6][0-9a-f]|7[0-9a-e])");
	private static final Pattern STAT_COUNT=Pattern.compile("(?:(男生|女生) ?)?共(0|[1-9][0-9]{0,6})人");
	private static final Set<String> ASSETS=Set.of("files","albums","highlights");
	private static final Set<String> REGION_GENERIC=Set.of("女生","男生","成员","群成员","合计","总计","其他","未知");

	static QQGroupRendered parse(JsonObject value,QQGroupRequest.Invite invite,String page){
		if(!invite.number.equals(string(value,"group_number")) || !QQGroupSource.validShareUrl(page)) return null;
		String title=text(value,"name",120,invite.url,page);
		if(title==null) return null;
		String intro=text(value,"description",1200,invite.url,page);
		String avatar=string(value,"avatar_url");
		if(!QQGroupSource.isAvatarFor(avatar,invite.number)) avatar=null;
		String cover=imageUrl(string(value,"cover_url"));
		String level=string(value,"level");
		if(level!=null && !level.matches("LV[0-9]{1,3}")) level=null;
		String date=string(value,"created_on");
		if(date!=null){
			try{ if(!date.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}") || LocalDate.parse(date).getYear()<1999) date=null; }
			catch(DateTimeParseException invalid){ date=null; }
		}
		var tags=new LinkedHashSet<String>();
		for(JsonElement tag:array(value,"tags",12)){
			String label=clean(asString(tag),24,invite.url,page);
			if(label!=null && !label.contains("\n") && !label.contains("\t")) tags.add(label);
		}
		Integer members=count(value.get("member_count"));
		var stats=new ArrayList<Stat>(3);
		var kinds=new HashSet<String>();
		for(JsonElement item:array(value,"distribution",3)){
			if(!item.isJsonObject()) continue;
			JsonObject row=item.getAsJsonObject();
			String kind=string(row,"kind"),label=text(row,"label",16,invite.url,page),detail=text(row,"text",32,invite.url,page);
			if(kind==null || label==null || detail==null || kinds.contains(kind)) continue;
			var count=STAT_COUNT.matcher(detail);
			if(!count.matches() || (count.group(1)!=null)!=kind.equals("gender")) continue;
			int subtotal=Integer.parseInt(count.group(2));
			if(subtotal>1_000_000 || members!=null && subtotal>members) continue;
			boolean valid=switch(kind){
				case "gender" -> label.matches("(?:100|[0-9]{1,2})%");
				case "region" -> label.matches("\\p{IsHan}{1,16}") && !REGION_GENERIC.contains(label);
				case "age" -> label.matches("[0-9]{2}后");
				default -> false;
			};
			if(valid){ kinds.add(kind); stats.add(new Stat(kind,label,detail)); }
		}
		var assets=new LinkedHashSet<String>();
		for(JsonElement asset:array(value,"assets",3)){
			String key=asString(asset);
			if(key!=null && ASSETS.contains(key)) assets.add(key);
		}
		return new QQGroupRendered(title,invite.number,members,intro,avatar,cover,level,
				List.copyOf(tags),date,List.copyOf(stats),List.copyOf(assets));
	}

	/** Build the upload by allowlist, not by serializing the page, URLs or image crops. */
	JsonObject observation(){
		String safeName=forUpload(name,false);
		if(safeName==null) return null;
		var data=new JsonObject();
		data.addProperty("name",safeName);
		data.addProperty("member_count",memberCount);
		data.addProperty("description",forUpload(description,true));
		data.addProperty("avatar_url",avatarUrl);
		data.addProperty("level",level);
		data.addProperty("created_on",createdOn);
		JsonArray labels=new JsonArray(),stats=new JsonArray(),entries=new JsonArray();
		var publicTags=new LinkedHashSet<String>();
		for(String tag:tags){
			String safeTag=forUpload(tag,false);
			if(safeTag!=null) publicTags.add(safeTag);
		}
		for(String tag:publicTags) labels.add(tag);
		for(Stat stat:distribution){
			var part=new JsonObject();
			part.addProperty("kind",stat.kind());
			part.addProperty("label",stat.label());
			part.addProperty("text",stat.text());
			stats.add(part);
		}
		for(String item:assets) entries.add(item);
		data.add("tags",labels);
		data.add("distribution",stats);
		data.add("assets",entries);
		return data;
	}

	private static String forUpload(String text,boolean multiline){
		if(text==null || !multiline && (text.contains("\n") || text.contains("\t"))) return null;
		String checked=fold(text);
		if(privateShape(checked)) return null;
		String safe=UPLOAD_HOST.matcher(text).replaceAll("").strip();
		String folded=fold(safe);
		if(!folded.equals(UPLOAD_HOST.matcher(checked).replaceAll("").strip())) return null;
		return VISIBLE_INK.matcher(folded).find() && !privateShape(folded) && !UPLOAD_HOST.matcher(folded).find() ? safe : null;
	}

	private static String fold(String value){
		return INVISIBLE.matcher(Normalizer.normalize(value,Normalizer.Form.NFKC)).replaceAll("");
	}

	private static boolean privateShape(String folded){
		if(UPLOAD_PRIVATE.matcher(folded).find() || MARKUP.matcher(folded).find()) return true;
		var escapes=ESCAPE.matcher(folded);
		if(!escapes.find()) return false;
		var decoded=new StringBuffer(folded.length());
		do{
			escapes.appendReplacement(decoded,Matcher.quoteReplacement(String.valueOf((char)Integer.parseInt(escapes.group(1),16))));
		}while(escapes.find());
		escapes.appendTail(decoded);
		return UPLOAD_PRIVATE.matcher(decoded).find() || MARKUP.matcher(decoded).find() || UPLOAD_HOST.matcher(decoded).find();
	}

	static String imageUrl(String value){
		if(value==null || value.length()>1024 || !value.startsWith("https://") || value.indexOf('?')>=0 || value.indexOf('#')>=0) return null;
		HttpUrl parsed=HttpUrl.parse(value);
		if(parsed==null || !parsed.toString().equals(value) || !parsed.username().isEmpty() || !parsed.password().isEmpty() || parsed.port()!=443) return null;
		String host=parsed.host();
		if(!(host.endsWith(".qlogo.cn") || host.endsWith(".gtimg.cn") || host.equals("qun.qq.com") || host.equals("static-res.qq.com")
				|| host.equals("qq-web.cdn-go.cn") || host.equals("open.mobile.qq.com"))) return null;
		String path=parsed.encodedPath();
		if(path.startsWith("/g/") || path.startsWith("/headimg_dl") || path.startsWith("/universal-share/")) return null;
		return value;
	}

	static String string(JsonObject object,String key){ return asString(object.get(key)); }

	private static String asString(JsonElement item){
		return item!=null && item.isJsonPrimitive() && item.getAsJsonPrimitive().isString() ? item.getAsString() : null;
	}

	private static Iterable<JsonElement> array(JsonObject object,String key,int limit){
		JsonElement item=object.get(key);
		return item!=null && item.isJsonArray() && item.getAsJsonArray().size()<=limit ? item.getAsJsonArray() : List.of();
	}

	private static Integer count(JsonElement item){
		if(item==null || !item.isJsonPrimitive() || !item.getAsJsonPrimitive().isNumber() || !item.getAsString().matches("0|[1-9][0-9]{0,6}")) return null;
		int value=item.getAsInt();
		return value<=1_000_000 ? value : null;
	}

	private static String text(JsonObject object,String key,int limit,String invite,String resolved){
		return clean(string(object,key),limit,invite,resolved);
	}

	private static String clean(String value,int limit,String invite,String resolved){
		if(value==null || value.length()>limit || UNSAFE.matcher(value).find() || MARKUP.matcher(value).find()) return null;
		String safe=LINK.matcher(value).replaceAll("").strip();
		for(String url:new String[]{invite,resolved}){
			HttpUrl parsed=HttpUrl.get(url);
			if(parsed.host().equals("qm.qq.com")){
				safe=safe.replace(parsed.encodedPath().substring(3),"");
			}else{
				for(String key:new String[]{"data","busi_data","authKey"}) safe=redact(safe,parsed.queryParameter(key));
				for(String entry:parsed.encodedQuery().split("&")){
					int index=entry.indexOf('=');
					if(index>0 && Set.of("data","busi_data","authKey").contains(entry.substring(0,index))) safe=redact(safe,entry.substring(index+1));
				}
			}
		}
		return VISIBLE_INK.matcher(safe).find() ? safe.strip() : null;
	}

	private static String redact(String text,String token){
		return token!=null && !token.isBlank() && (token.length()>=8 || token.equals(text.strip())) ? text.replace(token,"") : text;
	}
}
