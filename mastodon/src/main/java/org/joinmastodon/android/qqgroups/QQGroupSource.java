package org.joinmastodon.android.qqgroups;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;

import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.net.ConnectException;
import java.net.InetAddress;
import java.net.Proxy;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.LongPredicate;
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
	private static final String CARD="#__nuxt .group-v2 .group-base-info", PAGE=CARD+" ";
	private static final Pattern MEMBER_SUFFIX=Pattern.compile("(?:群成员|成员|人)\\z");
	private static final Pattern MEMBER_PLAIN=Pattern.compile("[0-9０-９]{1,7}");
	private static final Pattern MEMBER_GROUPED=Pattern.compile("[0-9０-９]{1,3}([ ,，\\u00a0\\u202f])[0-9０-９]{3}(?:\\1[0-9０-９]{3})?");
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

	/** A transient upstream failure. A negative delay means Retry-After exceeds the UI retry budget. */
	public static final class TemporaryFailure extends IOException{
		public final long retryDelayMillis;
		private TemporaryFailure(long retryDelayMillis){
			super("QQ group read temporarily unavailable");
			this.retryDelayMillis=retryDelayMillis;
		}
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
			// URLSearchParams skips empty segments between ampersands. Never rewrite the signed URL.
			if(key.isEmpty() && value==null) continue;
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
		return readPage(initial,pending,()->false,url->newCall(url,"text/html"));
	}

	/** Retry the same authorized read once, without delaying the first result that can be rendered. */
	public static Page readDetailPage(String initial,Consumer<Call> pending,BooleanSupplier cancelled,
			LongPredicate awaitRetry) throws IOException{
		return readDetailPage(initial,pending,cancelled,awaitRetry,url->newCall(url,"text/html"));
	}

	static Page readDetailPage(String initial,Consumer<Call> pending,BooleanSupplier cancelled,
			LongPredicate awaitRetry,Function<String,Call> calls) throws IOException{
		try{ return readPage(initial,pending,cancelled,calls); }
		catch(TemporaryFailure temporary){
			if(temporary.retryDelayMillis<0 || cancelled.getAsBoolean() || !awaitRetry.test(temporary.retryDelayMillis)) throw temporary;
			return readPage(initial,pending,cancelled,calls);
		}
	}

	private static Page readPage(String initial,Consumer<Call> pending,BooleanSupplier cancelled,
			Function<String,Call> calls) throws IOException{
		String url=initial;
		for(int hop=0;hop<2;hop++){
			if(cancelled.getAsBoolean() || !validShareUrl(url)) throw failed();
			Call call=calls.apply(url);
			pending.accept(call);
			try(Response response=call.execute()){
				if(cancelled.getAsBoolean() || !url.equals(response.request().url().toString())) throw failed();
				String target=response.header("Location");
				if(Set.of(301,302,303,307,308).contains(response.code())){
					if(hop!=0 || !url.startsWith("https://qm.qq.com/q/") || target==null || !target.startsWith("https://qun.qq.com/") || !validShareUrl(target)) throw failed();
					url=target;
					continue;
				}
				int status=response.code();
				if(status==429 || status>=500){
					if(status==429 || status==500 || status==502 || status==503 || status==504)
						throw new TemporaryFailure(retryDelayMillis(status,response.header("Retry-After"),System.currentTimeMillis()));
					throw failed();
				}
				if(!url.startsWith("https://qun.qq.com/") || !response.isSuccessful() || !isHtml(response.body()))
					return new Page(url,unavailable(State.UNAVAILABLE));
				String html=new String(readBytes(response.body(),MAX_HTML),StandardCharsets.UTF_8);
				if(cancelled.getAsBoolean()) throw failed();
				return new Page(url,parseHtml(html));
			}catch(TemporaryFailure temporary){ throw temporary; }
			catch(IOException io){
				if(!cancelled.getAsBoolean() && retryableTransport(io)) throw new TemporaryFailure(400);
				throw failed();
			}
		}
		throw failed();
	}

	public static boolean retryableTransport(IOException error){
		return error instanceof ConnectException || error instanceof EOFException || error instanceof SocketTimeoutException
				|| error instanceof InterruptedIOException && "timeout".equals(error.getMessage());
	}

	/** Limited to a delay short enough for an interactive retry; -1 leaves retry to the user. */
	public static long retryDelayMillis(int status,String retryAfter,long now){
		if(status!=429 && status!=500 && status!=502 && status!=503 && status!=504) return -1;
		if(retryAfter==null) return status==429 ? -1 : 400;
		String header=retryAfter.trim();
		try{
			long wait;
			if(header.matches("[0-9]+")) wait=Math.multiplyExact(Long.parseLong(header),1000);
			else wait=Math.subtractExact(ZonedDateTime.parse(header,DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli(),now);
			return wait>2_000 ? -1 : Math.max(400,wait);
		}catch(ArithmeticException | NumberFormatException | DateTimeParseException invalid){ return -1; }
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
		Element numberNode=unique(doc,PAGE+".detail-info .normal-code, "+PAGE+".detail-info .lianghao-code");
		String number=numbers(text(numberNode).replaceFirst("^\\s*(?:QQ)?群号\\s*[:：]\\s*", ""));
		String error=text(unique(doc,"#__nuxt .q-blank-page .q-blank-page__title"));
		if(BLOCK_WORDS.contains(error) && GROUP_NUMBER.matcher(number).matches())
			return new Observation(State.SUSPECTED,null,number,null,null,null);
		Element nameNode=unique(doc,PAGE+".group-name");
		String name=limit(text(nameNode),120);
		if(!error.isEmpty() || name.isEmpty() || !GROUP_NUMBER.matcher(number).matches()) return unavailable(State.UNAVAILABLE);

		Set<Element> cards=new HashSet<>(doc.select(CARD));
		Element card=owningCard(numberNode,cards);
		if(card==null || owningCard(nameNode,cards)!=card) return unavailable(State.UNAVAILABLE);
		// Do not infer a count on a page with more than one candidate card.
		Integer members=cards.size()==1 ? memberCount(unique(doc,PAGE+".detail-info .member-count")) : null;
		Element description=unique(doc,PAGE+".group-description__content"), avatar=unique(doc,PAGE+".avatar-wrapper img.avatar");
		String image=owningCard(avatar,cards)==card ? avatar.attr("src") : null;
		return new Observation(State.AVAILABLE,name,number,members,owningCard(description,cards)==card ? limit(description.text(),1200) : null,isAvatarFor(image,number) ? image : null);
	}

	private static Element unique(Document doc,String selector){ var result=doc.select(selector); return result.size()==1 ? result.first() : null; }
	private static String text(Element element){ return element==null ? "" : element.text(); }
	private static Element owningCard(Element element,Set<Element> cards){
		for(Element current=element;current!=null;current=current.parent()){
			if(cards.contains(current)) return current;
		}
		return null;
	}
	private static Integer memberCount(Element element){
		if(element==null) return null;
		// Keep the actual separators, unlike Element.text(), and only then normalize proven numeric tokens.
		String text=trimMemberText(MEMBER_SUFFIX.matcher(trimMemberText(element.wholeText())).replaceFirst(""));
		if(!MEMBER_PLAIN.matcher(text).matches() && !MEMBER_GROUPED.matcher(text).matches()) return null;
		String digits=numbers(text);
		if(digits.length()>7) return null;
		int count=Integer.parseInt(digits);
		return count<=1_000_000 ? count : null;
	}
	private static String trimMemberText(String text){
		int start=0,end=text.length();
		while(start<end && isMemberSpace(text.charAt(start))) start++;
		while(end>start && isMemberSpace(text.charAt(end-1))) end--;
		return text.substring(start,end);
	}
	private static boolean isMemberSpace(char c){ return Character.isSpaceChar(c) || c>='\t' && c<='\r' || c=='\ufeff'; }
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
