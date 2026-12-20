package org.joinmastodon.android.fragments.qqgroups;

import java.util.HashSet;
import java.util.regex.Pattern;

import okhttp3.HttpUrl;

/** Compares a browser address with an already validated, immutable QQ group share. */
final class QQGroupPageLocation{
	private static final String PATH="https://qun.qq.com/universal-share/share";
	private static final int MAX_ANCHOR=128;
	private static final Pattern ANCHOR=Pattern.compile("/?[A-Za-z0-9_~-]{0,"+MAX_ANCHOR+"}");
	private static final Pattern RESTRICTED=Pattern.compile("login|signin|verify|verification|captcha|security|challenge|blocked|denied|restrict|auth",Pattern.CASE_INSENSITIVE);
	private static final Pattern BAD_ESCAPE=Pattern.compile("%(?![0-9a-fA-F]{2})");

	enum Match{ EXACT, ANCHOR_ONLY, EQUIVALENT, CLEANED, OTHER_INVITE, OUTSIDE }

	private QQGroupPageLocation(){}

	static Match compare(String share,String url){
		if(share==null || !share.startsWith(PATH+"?") || url==null || url.length()>4096+MAX_ANCHOR+2) return Match.OUTSIDE;
		if(share.equals(url)) return Match.EXACT;
		int hash=url.indexOf('#');
		if(hash>=0){
			String anchor=url.substring(hash+1);
			if(!ANCHOR.matcher(anchor).matches() || RESTRICTED.matcher(anchor).find()) return Match.OUTSIDE;
			url=url.substring(0,hash);
			if(share.equals(url)) return Match.ANCHOR_ONLY;
		}
		if(url.equals(PATH)) return Match.CLEANED;
		if(!url.startsWith(PATH+"?") || url.length()>4096 || BAD_ESCAPE.matcher(url).find()) return Match.OUTSIDE;
		HttpUrl original=HttpUrl.parse(share), current=HttpUrl.parse(url);
		if(original==null || current==null || !url.equals(current.toString())) return Match.OUTSIDE;
		HashSet<String> seen=new HashSet<>();
		for(int i=0;i<current.querySize();i++){
			String key=current.queryParameterName(i), value=current.queryParameterValue(i);
			if(key.isEmpty() && value==null) continue;
			if(value==null || !seen.add(key) || !value.equals(original.queryParameter(key))) return Match.OTHER_INVITE;
		}
		// Removing signed parameters is safe only with independent proof of a same-document history update.
		for(String key:original.queryParameterNames()) if(!key.isEmpty() && !seen.contains(key)) return Match.CLEANED;
		return Match.EQUIVALENT;
	}
}
