package org.joinmastodon.android.fragments.qqgroups;

import android.annotation.SuppressLint;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.webkit.ClientCertRequest;
import android.webkit.CookieManager;
import android.webkit.GeolocationPermissions;
import android.webkit.HttpAuthHandler;
import android.webkit.JsPromptResult;
import android.webkit.JsResult;
import android.webkit.PermissionRequest;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.SslErrorHandler;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import androidx.webkit.Navigation;
import androidx.webkit.NavigationListener;
import androidx.webkit.Page;
import androidx.webkit.ProfileStore;
import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.zxing.BinaryBitmap;
import com.google.zxing.RGBLuminanceSource;
import com.google.zxing.ReaderException;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeReader;

import org.joinmastodon.android.api.requests.qqgroups.QQGroupRequest;
import org.joinmastodon.android.fragments.qqgroups.QQGroupReadDiagnostic.DomReason;
import org.joinmastodon.android.fragments.qqgroups.QQGroupReadDiagnostic.Phase;
import org.joinmastodon.android.qqgroups.QQGroupSource;
import org.json.JSONObject;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.UUID;

/** One user-initiated document. The site loads its own resources; only the top frame's rendered fields are sampled. */
final class QQGroupPageReader implements QQGroupDetailFragment.Reader{
	private static final int DEADLINE_MS=20_000, SAMPLE_MS=350, QUIET_MS=1_500, OPTIONAL_MS=6_000;
	private static final int MAX_DRAWS=8, LOCATION_GRACE_MS=1_500;
	private static final String PROFILE_PREFIX="abdl-qq-detail-";
	private static final String SCRIPT_TOKEN="__EXPECTED_HREF__", DIAGNOSTIC_TOKEN="__QQ_READER_DIAGNOSTICS__";
	private final FrameLayout host;
	private final QQGroupRequest.Invite invite;
	private final QQGroupDetailFragment.PageListener listener;
	private final QQGroupReadDiagnostic diagnostic;
	private final Handler ui=new Handler(Looper.getMainLooper());
	private final Runnable sample=this::sample,deadline=this::onDeadline;
	private final View.OnLayoutChangeListener layout=(v,l,t,r,b,oldL,oldT,oldR,oldB)->scheduleOpen();
	private WebView web;
	// The signed destination never follows a history rewrite. Only the exact address used for this DOM sample may change.
	private String profile,document,address,script,sampleScript,confirmedHistory;
	private History history;
	private int generation;
	private Phase paused;
	private final Runnable locationTimeout=()->{ if(active() && paused!=null) fail(false,Phase.LOCATION_TIMEOUT); };
	private record Images(String avatar,String cover,JsonElement avatarRect,JsonElement coverRect,JsonElement qrRect,int width,int height){}
	private String startedUrl,redirectTarget;
	private boolean started,closed,inFlight,finished,navigated,sampled,recommitting;
	private final View.OnAttachStateChangeListener attachment=new View.OnAttachStateChangeListener(){
		@Override public void onViewDetachedFromWindow(View view){
			if(!closed && view==web && document!=null) pause(Phase.VIEW_DETACHED);
		}
		@Override public void onViewAttachedToWindow(View view){
			if(!closed && view==web && paused==Phase.VIEW_DETACHED) scheduleSample(0);
		}
	};
	private long firstReady,lastChange,lastSample,expires;
	private DomReason lastWaitingReason;
	private QQGroupRendered latest;
	private Drawable avatar,cover,qr;
	private String avatarKey,coverKey;
	private JsonElement qrKey;
	private Images waitingForPixels,readyForPixels;
	private int draws;

	QQGroupPageReader(FrameLayout host,QQGroupRequest.Invite invite,QQGroupDetailFragment.PageListener listener,QQGroupReadDiagnostic diagnostic){
		this.host=host;
		this.invite=invite;
		this.listener=listener;
		this.diagnostic=diagnostic;
	}

	@Override public void start(){
		if(started || !active()) return;
		started=true;
		diagnostic.event(Phase.WEBVIEW_STARTED);
		expires=SystemClock.uptimeMillis()+DEADLINE_MS;
		host.addOnLayoutChangeListener(layout);
		ui.postAtTime(deadline,expires);
		// Let the native skeleton draw before initializing Chromium on the main thread.
		host.postOnAnimation(()->host.postOnAnimation(this::openWhenLaidOut));
	}

	private boolean active(){
		if(closed) return false;
		if(listener.active()) return true;
		close();
		return false;
	}

	private void scheduleOpen(){
		if(!closed && !navigated) ui.post(this::openWhenLaidOut);
	}

	private void openWhenLaidOut(){
		if(!host.isAttachedToWindow() || host.getWidth()<=0 || host.getHeight()<=0 || navigated || !active()) return;
		try{
			if(web==null) create();
			if(web.getWidth()<=0 || web.getHeight()<=0) return;
			navigated=true;
			host.removeOnLayoutChangeListener(layout);
			web.removeOnLayoutChangeListener(layout);
			diagnostic.event(Phase.NAVIGATION_STARTED);
			web.loadUrl(invite.url);
		}catch(IOException | RuntimeException unavailable){ fail(false,Phase.WEBVIEW_INIT_FAILED); }
	}

	@SuppressLint("SetJavaScriptEnabled")
	private void create() throws IOException{
		try(InputStream input=host.getContext().getAssets().open("qq_group_rendered.js")){
			script=new String(QQGroupSource.readBytes(input,48*1024),StandardCharsets.UTF_8);
		}
		if(!script.contains(SCRIPT_TOKEN) || !script.contains(DIAGNOSTIC_TOKEN)) throw new IOException("Missing QQ reader entry");
		script=script.replace(DIAGNOSTIC_TOKEN,Boolean.toString(QQGroupReadDiagnostic.enabled()));
		web=new WebView(host.getContext()){
			@Override public boolean dispatchTouchEvent(MotionEvent event){ return false; }
			@Override public boolean dispatchGenericMotionEvent(MotionEvent event){ return false; }
		};
		if(WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)){
			var store=ProfileStore.getInstance();
			for(String name:store.getAllProfileNames()) if(name.startsWith(PROFILE_PREFIX)) removeProfile(store,name);
			profile=PROFILE_PREFIX+UUID.randomUUID();
			WebViewCompat.setProfile(web,profile);
		}
		web.setVisibility(View.VISIBLE);
		web.setFocusable(false);
		web.setFocusableInTouchMode(false);
		web.setEnabled(false);
		web.setSaveEnabled(false);
		web.setSaveFromParentEnabled(false);
		web.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
		web.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
		WebSettings settings=web.getSettings();
		settings.setAllowContentAccess(false);
		settings.setAllowFileAccess(false);
		settings.setAllowFileAccessFromFileURLs(false);
		settings.setAllowUniversalAccessFromFileURLs(false);
		settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
		settings.setJavaScriptCanOpenWindowsAutomatically(false);
		settings.setSupportMultipleWindows(false);
		settings.setGeolocationEnabled(false);
		settings.setMediaPlaybackRequiresUserGesture(true);
		settings.setJavaScriptEnabled(true);
		settings.setDomStorageEnabled(profile!=null);
		settings.setCacheMode(WebSettings.LOAD_NO_CACHE);
		CookieManager.getInstance().setAcceptThirdPartyCookies(web,false);
		web.setWebViewClient(new Client());
		web.setWebChromeClient(new Chrome());
		web.addOnAttachStateChangeListener(attachment);
		if(WebViewFeature.isFeatureSupported(WebViewFeature.NAVIGATION_LISTENER)){
			try{
				history=new History();
				WebViewCompat.addNavigationListener(web,history);
			}catch(UnsupportedOperationException unsupported){ history=null; }
		}
		if(history==null) diagnostic.event(Phase.HISTORY_UNSUPPORTED);
		web.setDownloadListener((url,ua,disposition,mime,size)->fail(false,Phase.DOWNLOAD_BLOCKED));
		web.addOnLayoutChangeListener(layout);
		// An attached, visible WebView is needed for visual commits. The native surface above it is always opaque.
		host.addView(web,0,new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.MATCH_PARENT));
	}

	static boolean isDestination(String start,String url){
		if(!QQGroupSource.validShareUrl(start) || !QQGroupSource.validShareUrl(url)) return false;
		return url.startsWith("https://qun.qq.com/") && (start.equals(url) || start.startsWith("https://qm.qq.com/q/"));
	}

	private String approvedShare(){
		return invite.url.startsWith("https://qm.qq.com/q/") ? redirectTarget : invite.url;
	}

	private boolean current(){
		return !closed && !recommitting && paused==null && web!=null && web.getParent()==host
				&& web.isAttachedToWindow() && address!=null && address.equals(web.getUrl());
	}

	private void scheduleSample(int delay){
		if(closed || document==null || recommitting || inFlight) return;
		ui.removeCallbacks(sample);
		ui.postDelayed(sample,delay);
	}

	private void invalidateSample(){
		generation++;
		inFlight=false;
		ui.removeCallbacks(sample);
		boolean wasVisible=latest!=null;
		clearSnapshot();
		lastWaitingReason=null;
		if(wasVisible) listener.onIdentityLost();
	}

	private void pause(Phase reason){
		if(paused==null){
			ui.postDelayed(locationTimeout,LOCATION_GRACE_MS);
			invalidateSample();
		}
		if(paused!=reason) diagnostic.event(reason);
		paused=reason;
		scheduleSample(SAMPLE_MS);
	}

	private boolean allowedAddress(String url){
		var match=QQGroupPageLocation.compare(approvedShare(),url);
		if(match==QQGroupPageLocation.Match.OUTSIDE) fail(false,Phase.LOCATION_REJECTED);
		else if(match==QQGroupPageLocation.Match.OTHER_INVITE) fail(false,Phase.INVITE_CHANGED);
		else return true;
		return false;
	}

	private boolean syncLocation(){
		if(!web.isAttachedToWindow() || web.getParent()!=host){ pause(Phase.VIEW_DETACHED); return false; }
		String url=web.getUrl();
		if(url==null || url.isEmpty()){ pause(Phase.LOCATION_PENDING); return false; }
		if(confirmedHistory!=null && !url.equals(confirmedHistory)){
			if(!allowedAddress(url)) return false;
			pause(Phase.HISTORY_PENDING);
			return false;
		}
		if(!url.equals(address)){
			var match=QQGroupPageLocation.compare(document,url);
			switch(match){
				case OUTSIDE -> { fail(false,Phase.LOCATION_REJECTED); return false; }
				case OTHER_INVITE -> { fail(false,Phase.INVITE_CHANGED); return false; }
				case CLEANED -> {
					if(!url.equals(confirmedHistory)){
						if(history!=null) pause(Phase.HISTORY_UNCONFIRMED);
						else fail(false,Phase.HISTORY_UNCONFIRMED);
						return false;
					}
					diagnostic.event(Phase.HISTORY_CLEANED);
				}
				case ANCHOR_ONLY -> diagnostic.event(Phase.ANCHOR_CHANGED);
				case EQUIVALENT -> diagnostic.event(Phase.QUERY_EQUIVALENT);
				case EXACT -> { if(address!=null) diagnostic.event(Phase.SHARE_RESTORED); }
			}
			if(address!=null) invalidateSample();
			if(closed) return false;
			address=url;
			sampleScript=script.replace(SCRIPT_TOKEN,JSONObject.quote(url));
		}
		confirmedHistory=null;
		if(paused!=null){
			ui.removeCallbacks(locationTimeout);
			paused=null;
			diagnostic.event(Phase.SAMPLING_RESUMED);
		}
		return !closed;
	}

	private void committed(WebView view,String url,boolean complete){
		if(view!=web || !active()) return;
		String share=approvedShare();
		if(share==null){
			if(!invite.url.equals(url)) fail(false,Phase.NAVIGATION_REJECTED);
			return;
		}
		if(redirectTarget!=null && invite.url.equals(url)) return;
		if(!allowedAddress(url)) return;
		if(document==null){
			if(!isDestination(invite.url,share)){ fail(false,Phase.DESTINATION_REJECTED); return; }
			document=share;
			diagnostic.event(Phase.DOCUMENT_COMMITTED);
		}
		if(recommitting){
			recommitting=false;
			diagnostic.event(Phase.RECOMMITTED);
		}
		if(complete && !finished){
			finished=true;
			// Initial markup can remain unchanged for seconds before the application's first render.
			firstReady=lastChange=SystemClock.uptimeMillis();
			diagnostic.event(Phase.DOCUMENT_FINISHED);
		}
		if(syncLocation()) scheduleSample(0);
	}

	private void sample(){
		if(inFlight || recommitting || !active() || !syncLocation()) return;
		if(!sampled){ sampled=true; diagnostic.event(Phase.DOM_SAMPLING); }
		int token=generation;
		inFlight=true;
		try{
			web.evaluateJavascript(sampleScript,value->{
				if(!active() || token!=generation) return;
				inFlight=false;
				if(!syncLocation()) return;
				if(token!=generation){ scheduleSample(0); return; }
				try{ process(value); }
				catch(RuntimeException invalid){ fail(false,Phase.INVALID_SCRIPT_RESULT); }
			});
		}catch(RuntimeException unavailable){ fail(false,Phase.JS_EVALUATION_FAILED); }
	}

	private void process(String raw){
		if(raw==null || raw.length()>24*1024){ fail(false,Phase.INVALID_SCRIPT_RESULT); return; }
		JsonElement parsed=JsonParser.parseString(raw);
		if(!parsed.isJsonObject()){ fail(false,Phase.INVALID_SCRIPT_RESULT); return; }
		JsonObject value=parsed.getAsJsonObject();
		String state=QQGroupRendered.string(value,"state");
		if(!"ready".equals(state)){
			DomReason reason=DomReason.fromPage(QQGroupRendered.string(value,"diagnostic"));
			if("blocked".equals(state)){ fail(true,Phase.DOM_BLOCKED,reason); return; }
			if("location_changed".equals(state)){
				pause(Phase.SCRIPT_LOCATION_CHANGED);
				return;
			}
			if("loading".equals(state)){
				if(latest!=null){
					diagnostic.dom(Phase.DOM_LOST,reason);
					clearSnapshot();
					listener.onIdentityLost();
					if(!active()) return;
				}
				if(lastWaitingReason!=reason){ lastWaitingReason=reason; diagnostic.dom(Phase.DOM_WAITING,reason); }
				scheduleSample(SAMPLE_MS);
				return;
			}
			if("unavailable".equals(state)) fail(false,Phase.DOM_REJECTED,reason);
			else fail(false,Phase.INVALID_SCRIPT_RESULT);
			return;
		}
		String number=QQGroupRendered.string(value,"group_number");
		if(!invite.number.equals(number)){
			fail(false,number==null ? Phase.NATIVE_IDENTITY_REJECTED : Phase.GROUP_MISMATCH);
			return;
		}
		QQGroupRendered data=QQGroupRendered.parse(value,invite,document);
		if(data==null){ fail(false,Phase.NATIVE_IDENTITY_REJECTED); return; }
		long now=SystemClock.uptimeMillis();
		if(latest==null){
			firstReady=now;
			lastWaitingReason=null;
			diagnostic.event(Phase.DOM_READY);
		}
		if(!data.equals(latest)) lastChange=now;
		latest=data;
		lastSample=now;
		readPictures(value,data);
		boolean allReady=data.memberCount()!=null && avatar!=null && cover!=null && qr!=null
				&& data.description()!=null && data.level()!=null && !data.tags().isEmpty() && data.createdOn()!=null
				&& data.distribution().size()==3 && data.assets().size()==3;
		boolean settled=canSettle(finished,allReady,now-firstReady,now-lastChange);
		emit(settled);
		if(!settled) scheduleSample(SAMPLE_MS);
	}

	static boolean canSettle(boolean finished,boolean complete,long readyFor,long unchangedFor){
		return finished && unchangedFor>=QUIET_MS && (complete || readyFor>=OPTIONAL_MS);
	}

	private void onDeadline(){
		if(!active()) return;
		long now=SystemClock.uptimeMillis();
		if(finished && latest!=null && current() && !inFlight && now-lastSample<=2*SAMPLE_MS
				&& lastSample-lastChange>=QUIET_MS) emit(true);
		else if(lastWaitingReason!=null && latest==null) fail(false,Phase.READ_DEADLINE,lastWaitingReason);
		else fail(false,Phase.READ_DEADLINE);
	}

	private void emit(boolean settled){
		if(!active()) return;
		listener.onPage(latest,document,avatar,cover,qr,settled);
		if(settled) close();
	}

	private void readPictures(JsonObject value,QQGroupRendered data){
		JsonElement qrRect=value.get("qr_rect");
		if(!Objects.equals(avatarKey,data.avatarUrl())){ avatarKey=data.avatarUrl(); avatar=null; }
		if(!Objects.equals(coverKey,data.coverUrl())){ coverKey=data.coverUrl(); cover=null; }
		if(!Objects.equals(qrKey,qrRect)){ qrKey=qrRect; qr=null; }
		var images=new Images(avatarKey,coverKey,avatar==null ? value.get("avatar_rect") : null,
				cover==null ? value.get("cover_rect") : null,qr==null ? qrRect : null,web.getWidth(),web.getHeight());
		if(images.avatarRect()==null && images.coverRect()==null && images.qrRect()==null || draws>=MAX_DRAWS) return;
		if(images.equals(readyForPixels)){
			readyForPixels=null;
			draws++;
			if(avatarKey!=null && avatar==null) avatar=crop(images.avatarRect(),"avatar",256);
			if(coverKey!=null && cover==null) cover=crop(images.coverRect(),"cover",1200);
			if(qrKey!=null && qr==null){
				Drawable candidate=crop(images.qrRect(),"qr",512);
				if(candidate instanceof BitmapDrawable image){
					if(verifiedQr(image.getBitmap(),invite.url,document)) qr=candidate;
					else image.getBitmap().recycle();
				}
			}
			return;
		}
		if(waitingForPixels!=null) return;
		waitingForPixels=images;
		try{
			web.postVisualStateCallback(draws,new WebView.VisualStateCallback(){
				@Override public void onComplete(long requestId){
					if(!active() || !current() || waitingForPixels!=images) return;
					waitingForPixels=null;
					readyForPixels=images;
				}
			});
		}catch(RuntimeException unavailable){
			// Some providers cannot schedule a visual commit. Text still comes from the verified document.
			waitingForPixels=readyForPixels=null;
			draws=MAX_DRAWS;
		}
	}

	private Drawable crop(JsonElement bounds,String field,int maxWidth){
		if(bounds==null || !bounds.isJsonObject() || !current() || web.getWidth()<=0 || web.getHeight()<=0
				|| web.getScrollX()!=0 || web.getScrollY()!=0) return null;
		JsonObject rect=bounds.getAsJsonObject();
		float width=dimension(rect,"width"), height=dimension(rect,"height"), viewport=dimension(rect,"viewportWidth");
		float left=dimension(rect,"x"), top=dimension(rect,"y");
		if(!(width>=12 && height>=12 && viewport>=100 && viewport<=4096 && left>=0 && top>=0 && left+width<=viewport+1)) return null;
		float scale=web.getWidth()/viewport;
		if((top+height)*scale>web.getHeight()+1) return null;
		float ratio=width/height;
		if(field.equals("cover") ? ratio<1.2f || ratio>5f || width<viewport*.65f : ratio<.8f || ratio>1.25f || width>viewport*.85f) return null;
		float reduce=Math.min(1,maxWidth/(width*scale));
		int w=Math.round(width*scale*reduce),h=Math.round(height*scale*reduce);
		if(w<12 || h<12 || w>maxWidth || h>1100) return null;
		Bitmap image=null;
		boolean keep=false;
		try{
			image=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);
			Canvas canvas=new Canvas(image);
			canvas.scale(reduce,reduce);
			canvas.translate(-left*scale,-top*scale);
			web.draw(canvas);
			if(!hasPixels(image)) return null;
			var drawable=new BitmapDrawable(host.getResources(),image);
			keep=true;
			return drawable;
		}catch(RuntimeException | OutOfMemoryError unavailable){
			return null;
		}finally{
			if(image!=null && !keep) image.recycle();
		}
	}

	private static boolean hasPixels(Bitmap image){
		int w=image.getWidth(),h=image.getHeight(),color=image.getPixel(w/2,h/2);
		if((color>>>24)!=255) return false;
		boolean varied=false;
		for(int x=1;x<w;x+=Math.max(1,w/11)) for(int y=1;y<h;y+=Math.max(1,h/11)){
			int pixel=image.getPixel(x,y);
			if((pixel>>>24)!=255) return false;
			varied|=pixel!=color;
		}
		return varied;
	}

	private static float dimension(JsonObject value,String key){
		JsonElement field=value.get(key);
		return field!=null && field.isJsonPrimitive() && field.getAsJsonPrimitive().isNumber() ? field.getAsFloat() : Float.NaN;
	}

	private static boolean verifiedQr(Bitmap image,String original,String resolved){
		try{
			int w=image.getWidth(),h=image.getHeight();
			int[] pixels=new int[w*h];
			image.getPixels(pixels,0,w,0,0,w,h);
			String url=new QRCodeReader().decode(new BinaryBitmap(new HybridBinarizer(new RGBLuminanceSource(w,h,pixels)))).getText();
			return original.equals(url) || resolved.equals(url);
		}catch(ReaderException | RuntimeException unknown){ return false; }
	}

	private void fail(boolean verification,Phase phase){
		if(closed) return;
		diagnostic.event(phase);
		finishFailure(verification);
	}

	private void fail(boolean verification,Phase phase,DomReason reason){
		if(closed) return;
		diagnostic.dom(phase,reason);
		finishFailure(verification);
	}

	private void finishFailure(boolean verification){
		if(closed) return;
		boolean notify=listener.active();
		close();
		if(notify) listener.onFailure(verification);
	}

	@Override public void close(){
		if(closed) return;
		closed=true;
		ui.removeCallbacksAndMessages(null);
		host.removeOnLayoutChangeListener(layout);
		WebView old=web;
		web=null;
		if(old!=null){
			old.removeOnLayoutChangeListener(layout);
			old.removeOnAttachStateChangeListener(attachment);
			if(history!=null){
				try{ WebViewCompat.removeNavigationListener(old,history); }
				catch(UnsupportedOperationException ignored){ /* A provider can lose this feature during teardown. */ }
			}
			host.removeView(old);
			old.stopLoading();
			old.setWebChromeClient(null);
			old.setWebViewClient(new WebViewClient());
			old.destroy();
		}
		if(profile!=null) removeProfile(ProfileStore.getInstance(),profile);
		history=null;
		script=sampleScript=document=address=startedUrl=redirectTarget=confirmedHistory=null;
		clearSnapshot();
	}

	private void clearSnapshot(){
		latest=null;
		firstReady=lastChange=lastSample=0;
		avatar=cover=qr=null;
		avatarKey=coverKey=null;
		qrKey=null;
		waitingForPixels=readyForPixels=null;
	}

	private static void removeProfile(ProfileStore store,String name){
		try{ store.deleteProfile(name); }
		catch(IllegalStateException | UnsupportedOperationException unavailable){ /* Some providers retain a loaded profile until process exit. */ }
	}

	private final class History implements NavigationListener{
		private Page page;

		@Override public void onNavigationCompleted(Navigation navigation){
			if(history!=this || !active() || !navigated || !navigation.didCommit()) return;
			if(navigation.didCommitErrorPage()){ fail(false,Phase.DOCUMENT_ERROR); return; }
			String url=navigation.getUrl();
			if(!navigation.isSameDocument()){
				if(!isDestination(invite.url,url) || !url.equals(approvedShare())){
					if(document==null && (invite.url.equals(url) || "about:blank".equals(url))) return;
					fail(false,Phase.DOCUMENT_REPLACED);
					return;
				}
				if(page!=null && page!=navigation.getPage()){
					fail(false,Phase.DOCUMENT_REPLACED);
					return;
				}
				page=navigation.getPage();
				return;
			}
			if(page==null || page!=navigation.getPage()){
				fail(false,Phase.HISTORY_PAGE_CHANGED);
				return;
			}
			if(!allowedAddress(url)) return;
			confirmedHistory=url.equals(address) ? null : url;
			diagnostic.event(Phase.HISTORY_CONFIRMED);
			if(document!=null && (confirmedHistory!=null || paused!=null)){
				invalidateSample();
				scheduleSample(0);
			}
		}
	}

	private final class Client extends WebViewClient{
		@Override public boolean shouldOverrideUrlLoading(WebView view,WebResourceRequest request){
			if(view!=web || !active()) return true;
			Uri target=request.getUrl();
			if(!request.isForMainFrame()) return !"https".equals(target.getScheme());
			String url=target.toString();
			if(redirectTarget==null && document==null && invite.url.startsWith("https://qm.qq.com/q/") && request.isRedirect()
					&& "GET".equals(request.getMethod()) && isDestination(invite.url,url)){
				redirectTarget=url;
				diagnostic.event(Phase.SHORT_REDIRECT_ACCEPTED);
				return false;
			}
			if(document!=null && !request.isRedirect() && "GET".equals(request.getMethod())){
				// Cancel the handoff, not the page that is still rendering behind it. Never dispatch an Intent here.
				var match=QQGroupPageLocation.compare(document,url);
				boolean handoff="mqqapi".equalsIgnoreCase(target.getScheme()) || "mqq".equalsIgnoreCase(target.getScheme());
				if(handoff || match==QQGroupPageLocation.Match.EXACT || match==QQGroupPageLocation.Match.EQUIVALENT
						|| match==QQGroupPageLocation.Match.ANCHOR_ONLY){
					diagnostic.event(handoff ? Phase.QQ_APP_BLOCKED : Phase.RELOAD_BLOCKED);
					if(!recommitting && !current()){
						// The pending target can still be reported by getUrl() inside this callback.
						invalidateSample();
						scheduleSample(0);
					}
					return true;
				}
			}
			fail(false,document==null ? Phase.NAVIGATION_REJECTED : Phase.EXTERNAL_REJECTED);
			return true;
		}
		@Override public void onPageStarted(WebView view,String url,Bitmap icon){
			if(view!=web || !active()) return;
			if(document!=null){
				if(!document.equals(url)){ fail(false,Phase.MAIN_FRAME_REJECTED); return; }
				if(!recommitting){
					recommitting=true;
					finished=false;
					confirmedHistory=null;
					address=sampleScript=null;
					invalidateSample();
					diagnostic.event(Phase.RECOMMIT_WAITING);
				}
				return;
			}
			if(url==null || !(invite.url.equals(url) || url.equals(redirectTarget))){
				fail(false,Phase.MAIN_FRAME_REJECTED);
				return;
			}
			if(url.equals(startedUrl)){ diagnostic.event(Phase.MAIN_FRAME_REPEATED); return; }
			startedUrl=url;
			diagnostic.event(Phase.MAIN_FRAME_STARTED);
		}
		@Override public void onPageCommitVisible(WebView view,String url){ committed(view,url,false); }
		@Override public void onPageFinished(WebView view,String url){ committed(view,url,true); }
		@Override public void onReceivedError(WebView view,WebResourceRequest request,WebResourceError error){
			if(view!=web || !request.isForMainFrame()) return;
			diagnostic.networkError(error.getErrorCode());
			finishFailure(false);
		}
		@Override public void onReceivedHttpError(WebView view,WebResourceRequest request,WebResourceResponse response){
			if(view!=web || !request.isForMainFrame()) return;
			diagnostic.http(Phase.PAGE_HTTP_ERROR,response.getStatusCode());
			finishFailure(false);
		}
		@Override public void onReceivedSslError(WebView view,SslErrorHandler handler,android.net.http.SslError error){ handler.cancel(); if(view==web) fail(false,Phase.PAGE_TLS_ERROR); }
		@Override public void onReceivedHttpAuthRequest(WebView view,HttpAuthHandler handler,String host,String realm){ handler.cancel(); if(view==web) fail(true,Phase.PAGE_AUTH_REQUIRED); }
		@Override public void onReceivedClientCertRequest(WebView view,ClientCertRequest request){ request.cancel(); if(view==web) fail(true,Phase.PAGE_CERT_REQUIRED); }
		@Override public boolean onRenderProcessGone(WebView view,RenderProcessGoneDetail detail){
			if(!closed && view==web){
				web=null;
				view.removeOnLayoutChangeListener(layout);
				host.removeView(view);
				view.destroy();
				fail(false,Phase.RENDERER_GONE);
			}
			return true;
		}
	}

	private static final class Chrome extends WebChromeClient{
		@Override public void onPermissionRequest(PermissionRequest request){ request.deny(); }
		@Override public void onGeolocationPermissionsShowPrompt(String origin,GeolocationPermissions.Callback callback){ callback.invoke(origin,false,false); }
		@Override public boolean onCreateWindow(WebView view,boolean dialog,boolean gesture,android.os.Message result){ return false; }
		@Override public boolean onShowFileChooser(WebView view,android.webkit.ValueCallback<Uri[]> callback,FileChooserParams params){ callback.onReceiveValue(null); return true; }
		@Override public boolean onJsAlert(WebView view,String url,String message,JsResult result){ result.cancel(); return true; }
		@Override public boolean onJsConfirm(WebView view,String url,String message,JsResult result){ result.cancel(); return true; }
		@Override public boolean onJsPrompt(WebView view,String url,String message,String value,JsPromptResult result){ result.cancel(); return true; }
		@Override public boolean onConsoleMessage(android.webkit.ConsoleMessage message){ return true; }
	}
}
