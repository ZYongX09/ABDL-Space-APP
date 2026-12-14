package org.joinmastodon.android.qqgroups;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.Proxy;
import java.net.URI;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.regex.Pattern;

import okhttp3.Call;
import okhttp3.CookieJar;
import okhttp3.Dns;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/** Public QQ share reads. No site client, cookies, proxy credentials or automatic redirects. */
public final class QQGroupSource{
	private static final String SHARE_HOST="qun.qq.com", SHORT_HOST="qm.qq.com";
	private static final Pattern GROUP_NUMBER=Pattern.compile("[1-9][0-9]{4,19}");
	private static final Pattern SHARE_SHAPE=Pattern.compile("https://(?:qun|qm)\\.qq\\.com/[A-Za-z0-9/_-]+(?:\\?[\\x21-\\x7e]+)?");
	private static final Pattern AVATAR=Pattern.compile("https://p\\.qlogo\\.cn/gh/[1-9][0-9]{4,19}/(?:[A-Za-z0-9._~-]{1,96}/){1,2}");
	// Android rejects UNICODE_CHARACTER_CLASS; spell out the Unicode whitespace separators.
	private static final Pattern URL_IN_TEXT=Pattern.compile("https://[^\\p{Z}\\u0009-\\u000d\\u0085<>\"'，。；！？【】（）《》、]+",Pattern.CASE_INSENSITIVE);
	private static final Set<String> SHARE_KEYS=Set.of("ac","authKey","busi_data","data","svctype","tempid");
	private static final Set<String> BLOCK_WORDS=Set.of("该群聊已被封禁","该群已被封禁","此群聊已被封禁","群聊已被封禁");
	private static final String PAGE="#__nuxt .group-v2 .group-base-info ";
	private static final int MAX_HTML=512*1024;
	static final String MOBILE_UA="Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/135.0.0.0 Mobile Safari/537.36";
	private static final OkHttpClient CLIENT=new OkHttpClient.Builder().proxy(Proxy.NO_PROXY).cookieJar(CookieJar.NO_COOKIES)
			.dns(QQGroupSource::publicAddresses).followRedirects(false).followSslRedirects(false)
			.retryOnConnectionFailure(false).callTimeout(9,TimeUnit.SECONDS).build();

	private QQGroupSource(){}
	public enum State{ AVAILABLE, SUSPECTED, UNAVAILABLE }
	public static final class Observation{
		public final State state;
		public final String name, groupNumber, description, avatarUrl;
		public final Integer memberCount;
		private Observation(State state,String name,String groupNumber,Integer memberCount,String description,String avatarUrl){
			this.state=state; this.name=name; this.groupNumber=groupNumber; this.memberCount=memberCount;
			this.description=description; this.avatarUrl=avatarUrl;
		}
	}
	public static final class Page{
		public final String finalUrl;
		public final Observation observation;
		private Page(String finalUrl,Observation observation){ this.finalUrl=finalUrl; this.observation=observation; }
	}

	public static boolean validShareUrl(String url){
		if(url==null || url.length()>4096 || !SHARE_SHAPE.matcher(url).matches() || url.matches(".*[\\\\#<>\"'].*") || Pattern.compile("%(?![0-9a-fA-F]{2})").matcher(url).find()) return false;
		HttpUrl parsed=HttpUrl.parse(url);
		if(parsed==null || !url.equals(parsed.toString())) return false;
		if(SHORT_HOST.equals(parsed.host())) return parsed.encodedPath().matches("/q/[A-Za-z0-9_-]{4,128}") && parsed.encodedQuery()==null;
		if(!SHARE_HOST.equals(parsed.host()) || !"/universal-share/share".equals(parsed.encodedPath()) || !"h5_group_info".equals(parsed.queryParameter("tempid"))) return false;
		HashSet<String> seen=new HashSet<>();
		for(int i=0;i<parsed.querySize();i++){
			String key=parsed.queryParameterName(i), value=parsed.queryParameterValue(i);
			if(!SHARE_KEYS.contains(key) || !seen.add(key) || value==null || !value.matches("[\\x21-\\x7e]+")) return false;
		}
		return seen.containsAll(Set.of("authKey","busi_data","data","tempid"));
	}

	/** Preserve signed query bytes. Do not guess among multiple distinct valid links in a paste. */
	public static List<String> extractLinks(String text){
		if(text==null || text.length()>16*1024) return List.of();
		LinkedHashSet<String> valid=new LinkedHashSet<>();
		var candidates=URL_IN_TEXT.matcher(text);
		while(candidates.find()){
			String candidate=candidates.group().replaceFirst("[).,;!?\\]}]+$", "");
			if(validShareUrl(candidate)) valid.add(candidate);
		}
		return new ArrayList<>(valid);
	}

	public static boolean validAvatarUrl(String url){
		if(url==null || !AVATAR.matcher(url).matches()) return false;
		HttpUrl parsed=HttpUrl.parse(url);
		return parsed!=null && url.equals(parsed.toString());
	}

	public static boolean isAvatarFor(String url,String group){
		return group!=null && GROUP_NUMBER.matcher(group).matches() && validAvatarUrl(url) && url.startsWith("https://p.qlogo.cn/gh/"+group+"/");
	}

	public static Observation read(String url) throws IOException{ return read(url,call->{}); }
	public static Observation read(String url,Consumer<Call> pending) throws IOException{ return readPage(url,pending).observation; }

	/** Read the actual public SSR, even when system WebView/JS is unavailable. */
	public static Page readPage(String initial,Consumer<Call> pending) throws IOException{
		String url=initial;
		for(int hop=0;hop<2;hop++){
			if(!validShareUrl(url)) throw failed();
			Call call=newCall(url, "text/html");
			pending.accept(call);
			try(Response response=call.execute()){
				if(!url.equals(response.request().url().toString())) throw failed();
				if(Set.of(301,302,303,307,308).contains(response.code())){
					String target=response.header("Location");
					if(hop!=0 || !url.startsWith("https://qm.qq.com/q/") || target==null || !target.startsWith("https://qun.qq.com/") || !validShareUrl(target)) throw failed();
					url=target;
					continue;
				}
				if(response.code()==429 || response.code()>=500) throw failed();
				if(!url.startsWith("https://qun.qq.com/") || !response.isSuccessful() || !isHtml(response.body())) return new Page(url,unavailable(State.UNAVAILABLE));
				return new Page(url,parseHtml(new String(readBytes(response.body(),MAX_HTML),StandardCharsets.UTF_8)));
			}catch(IOException ignored){ throw failed(); }
		}
		throw failed();
	}

	/** Only call after checking a fixed allowed QQ URL. Carries no first-party state. */
	public static Call newCall(String url,String accept){
		return CLIENT.newCall(new Request.Builder().url(url).header("Accept",accept)
				.header("User-Agent",MOBILE_UA).header("Accept-Language","zh-CN,zh;q=0.9")
				.header("Cache-Control","no-cache, no-store").build());
	}

	public static byte[] readBytes(ResponseBody body,int limit) throws IOException{
		if(body==null || body.contentLength()>limit) throw failed();
		return readBytes(body.byteStream(),limit);
	}

	public static byte[] readBytes(InputStream stream,int limit) throws IOException{
		if(stream==null || limit<=0) throw failed();
		try(InputStream input=stream; ByteArrayOutputStream bytes=new ByteArrayOutputStream()){
			byte[] chunk=new byte[8192];
			int count;
			while((count=input.read(chunk))!=-1){
				if(count>limit-bytes.size()) throw failed();
				bytes.write(chunk,0,count);
			}
			return bytes.toByteArray();
		}
	}

	private static boolean isHtml(ResponseBody body){
		var type=body==null ? null : body.contentType();
		return type!=null && "text".equals(type.type()) && "html".equals(type.subtype());
	}

	/** Match only the group card; copy/share text, image alt text and the invite's query are not metadata. */
	public static Observation parseHtml(String html){
		if(html==null || html.length()>MAX_HTML) return unavailable(State.UNAVAILABLE);
		Document doc=Jsoup.parse(html);
		String number=numbers(text(doc,PAGE+".detail-info .normal-code, "+PAGE+".detail-info .lianghao-code").replaceFirst("^\\s*(?:QQ)?群号\\s*[:：]\\s*", ""));
		String error=text(doc,"#__nuxt .q-blank-page .q-blank-page__title");
		if(BLOCK_WORDS.contains(error) && GROUP_NUMBER.matcher(number).matches())
			return new Observation(State.SUSPECTED,null,number,null,null,null);
		String name=limit(text(doc,PAGE+".group-name"),120);
		if(!error.isEmpty() || name.isEmpty() || !GROUP_NUMBER.matcher(number).matches()) return unavailable(State.UNAVAILABLE);
		String memberText=numbers(text(doc,PAGE+".detail-info .member-count").replaceFirst("(?:群成员|成员|人)\\s*$", ""));
		Integer memberCount=memberText.matches("[0-9]{1,7}") && Integer.parseInt(memberText)<=1_000_000 ? Integer.valueOf(memberText) : null;
		Element description=unique(doc,PAGE+".group-description__content"), avatar=unique(doc,PAGE+".avatar-wrapper img.avatar");
		String image=avatar==null ? null : avatar.attr("src");
		return new Observation(State.AVAILABLE,name,number,memberCount,description==null ? null : limit(description.text(),1200),isAvatarFor(image,number) ? image : null);
	}

	private static Element unique(Document doc,String selector){ var result=doc.select(selector); return result.size()==1 ? result.first() : null; }
	private static String text(Document doc,String selector){ Element el=unique(doc,selector); return el==null ? "" : el.text(); }
	private static String numbers(String s){
		StringBuilder out=new StringBuilder();
		for(int i=0;i<s.length();i++){
			char c=s.charAt(i);
			if(" ,，\u00a0\u202f".indexOf(c)<0) out.append(c>='０' && c<='９' ? (char)(c-0xfee0) : c);
		}
		return out.toString().strip();
	}
	private static String limit(String text,int max){
		String clean=text.replaceAll("[\\x00-\\x08\\x0b-\\x1f\\x7f]", "").trim();
		if(clean.length()<=max) return clean;
		return clean.substring(0,Character.isHighSurrogate(clean.charAt(max-1)) ? max-1 : max);
	}
	private static Observation unavailable(State state){ return new Observation(state,null,null,null,null,null); }
	private static IOException failed(){ return new IOException("QQ group read unavailable"); }

	/** Build a fresh QQ card intent URI only for the vendor's exact user-initiated route and current invite. */
	public static android.net.Uri qqJoinUri(String proposal,String expectedShare,String number){
		if(proposal==null || proposal.length()>4096 || !validShareUrl(expectedShare) || number==null || !GROUP_NUMBER.matcher(number).matches()) return null;
		try{
			URI raw=new URI(proposal);
			if(!"mqqapi".equals(raw.getScheme()) || !"card".equals(raw.getRawAuthority()) || !"/show_pslcard".equals(raw.getRawPath())
					|| raw.getRawFragment()!=null || raw.getRawQuery()==null) return null;
			HttpUrl args=HttpUrl.parse("https://qun.qq.com/?"+raw.getRawQuery()), original=HttpUrl.parse(expectedShare);
			if(args==null || original==null || args.querySize()!=6) return null;
			String auth=original.queryParameter("authKey"), source=args.queryParameter("wSourceSubID");
			if(!"group".equals(args.queryParameter("card_type")) || !number.equals(args.queryParameter("uin")) || !"1".equals(args.queryParameter("version"))
					|| !"app".equals(args.queryParameter("src_type")) || auth==null || !auth.equals(args.queryParameter("authSig"))
					|| !Set.of("1026","1027","1028").contains(source==null ? "" : source)) return null;
			return joinUri(number,auth,source);
		}catch(Exception invalid){ return null; }
	}

	/** The native Open QQ button never takes an app URI from page script. */
	public static android.net.Uri qqJoinUriForShare(String shareUrl,String number){
		if(!validShareUrl(shareUrl) || number==null || !GROUP_NUMBER.matcher(number).matches()) return null;
		String auth=HttpUrl.get(shareUrl).queryParameter("authKey");
		return auth==null ? null : joinUri(number,auth,"1028");
	}

	private static android.net.Uri joinUri(String number,String auth,String source){
		return new android.net.Uri.Builder().scheme("mqqapi").authority("card").path("/show_pslcard")
				.appendQueryParameter("src_type","app").appendQueryParameter("version","1").appendQueryParameter("uin",number)
				.appendQueryParameter("card_type","group").appendQueryParameter("wSourceSubID",source).appendQueryParameter("authSig",auth).build();
	}

	private static List<InetAddress> publicAddresses(String host) throws UnknownHostException{
		if(!Set.of(SHARE_HOST,SHORT_HOST,"p.qlogo.cn","qh.qlogo.cn","static-res.qq.com","qq-web.cdn-go.cn","qzonestyle.gtimg.cn","open.mobile.qq.com","tam.cdn-go.cn").contains(host)) throw new UnknownHostException("QQ resource host unsupported");
		List<InetAddress> values=Dns.SYSTEM.lookup(host);
		if(values.isEmpty() || values.stream().anyMatch(a->!isPublicAddress(a))) throw new UnknownHostException("QQ resource is not publicly reachable");
		return values;
	}

	static boolean isPublicAddress(InetAddress address){
		byte[] ip=address.getAddress();
		int a=ip[0]&255,b=ip[1]&255,c=ip[2]&255;
		if(ip.length==4) return a>0 && a<224 && a!=10 && a!=127 && !(a==100 && b>=64 && b<=127)
				&& !(a==169 && b==254) && !(a==172 && b>=16 && b<=31) && !(a==192 && (b==168 || b==0 && (c==0 || c==2) || b==88 && c==99))
				&& !(a==198 && (b==18 || b==19 || b==51 && c==100)) && !(a==203 && b==0 && c==113);
		int first=(a<<8)|b,second=(c<<8)|(ip[3]&255);
		return first>=0x2000 && first<0x4000 && first!=0x2002 && first!=0x3fff && !(first==0x2001 && (second<0x0200 || second==0x0db8));
	}
}
