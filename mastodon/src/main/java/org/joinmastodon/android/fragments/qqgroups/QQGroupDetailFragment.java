package org.joinmastodon.android.fragments.qqgroups;

import android.app.Fragment;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.GeolocationPermissions;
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
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import org.joinmastodon.android.R;
import org.joinmastodon.android.api.MastodonErrorResponse;
import org.joinmastodon.android.api.requests.qqgroups.QQGroupRequest;
import org.joinmastodon.android.api.session.AccountSession;
import org.joinmastodon.android.api.session.AccountSessionManager;
import org.joinmastodon.android.api.session.ContentAccessCoordinator;
import org.joinmastodon.android.qqgroups.QQGroupRetirements;
import org.joinmastodon.android.qqgroups.QQGroupSource;
import org.joinmastodon.android.ui.utils.UiUtils;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;

import androidx.annotation.Nullable;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;
import me.grishka.appkit.Nav;
import me.grishka.appkit.api.Callback;
import me.grishka.appkit.api.ErrorResponse;
import okhttp3.Call;

/** A QQ invite is fetched only for the active account and never used as a first-party request target. */
public class QQGroupDetailFragment extends Fragment{
	private static final long WEB_PAGE_TIMEOUT_MS=20_000;
	private final Handler ui=new Handler(Looper.getMainLooper());
	private Runnable pageTimeout;
	private String account, groupID, headerScript;
	private volatile String loadedInvite;
	private AccountSession session;
	private ContentAccessCoordinator.Owner owner;
	private FrameLayout webContainer;
	private volatile WebView webView;
	private ProgressBar progress;
	private View errorPanel;
	private ImageView errorIcon;
	private TextView errorText;
	private Button retry, openQQ;
	private Uri joinUri;
	private QQGroupRequest<QQGroupRequest.Group> detailRequest, refreshRequest;
	private ContentAccessCoordinator.Cancelable gateSubscription;
	private SharedPreferences accountPreferences;
	private ExecutorService metadataExecutor;
	private PageRead metadataRead;
	private volatile int generation;

	private final SharedPreferences.OnSharedPreferenceChangeListener accountListener=(prefs,key)->{
		if("lastActiveAccount".equals(key)) ui.post(()->{ if(webContainer!=null && !currentSession()) finish(); });
	};

	@Override public void onCreate(Bundle state){
		super.onCreate(state);
		account=getArguments()==null ? null : getArguments().getString("account");
		groupID=getArguments()==null ? null : getArguments().getString("groupID");
		session=account==null ? null : AccountSessionManager.getInstance().tryGetAccount(account);
		owner=QQGroupRequest.isSupported(session) ? session.getContentAccessCoordinator().capture() : null;
	}

	@Override public View onCreateView(LayoutInflater inflater, @Nullable ViewGroup container, Bundle state){
		View root=inflater.inflate(R.layout.fragment_qq_group_detail, container, false);
		webContainer=root.findViewById(R.id.qq_group_web_container);
		progress=root.findViewById(R.id.qq_group_progress);
		errorPanel=root.findViewById(R.id.qq_group_error);
		errorIcon=root.findViewById(R.id.qq_group_error_icon);
		errorText=root.findViewById(R.id.qq_group_error_text);
		retry=root.findViewById(R.id.qq_group_retry);
		openQQ=root.findViewById(R.id.qq_group_open_qq);
		metadataExecutor=Executors.newSingleThreadExecutor();
		root.findViewById(R.id.qq_group_detail_back_button).setOnClickListener(v->finish());
		retry.setOnClickListener(v->loadDetail(false));
		openQQ.setOnClickListener(v->{ if(currentSession() && joinUri!=null) launchQQ(joinUri); });
		ViewCompat.setOnApplyWindowInsetsListener(root, (view, insets)->{
			Insets bars=insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
			view.setPadding(bars.left, bars.top, bars.right, bars.bottom);
			return insets;
		});
		ViewCompat.requestApplyInsets(root);
		return root;
	}

	@Override public void onViewCreated(View view, Bundle state){
		super.onViewCreated(view, state);
		if(!QQGroupRequest.isId(groupID) || !currentSession()){
			showError(R.string.qq_group_detail_account_unavailable, false);
			return;
		}
		accountPreferences=getActivity().getSharedPreferences("account_manager", Context.MODE_PRIVATE);
		accountPreferences.registerOnSharedPreferenceChangeListener(accountListener);
		gateSubscription=session.getContentAccessCoordinator().observe(snapshot->{
			if(snapshot.withholdsContent()) ui.post(()->{ if(webContainer!=null) finish(); });
		});
		loadDetail(false);
	}

	@Override public void onResume(){
		super.onResume();
		if(webView!=null && !currentSession()) finish();
	}

	private boolean currentSession(){
		var sessions=AccountSessionManager.getInstance();
		return session!=null && account.equals(sessions.getLastActiveAccountID()) && sessions.tryGetAccount(account)==session
				&& owner!=null && owner.canFetchMedia();
	}

	private boolean accepts(int token){ return webContainer!=null && token==generation && currentSession(); }

	private void loadDetail(boolean retried){
		if(webContainer==null || !currentSession()) return;
		cancelPending();
		destroyWebContent();
		if(QQGroupRetirements.isRemoved(groupID)){ showRemoved(); return; }
		int token=generation;
		errorPanel.setVisibility(View.GONE);
		progress.setVisibility(View.VISIBLE);
		detailRequest=QQGroupRequest.detail(groupID);
		detailRequest.bindNBWSession(session);
		detailRequest.setNBWCancellationCleanup(()->{
			if(!accepts(token)) return;
			detailRequest=null;
			showError(R.string.qq_group_detail_unavailable, true);
		});
		detailRequest.setCallback(new Callback<>(){
			@Override public void onSuccess(QQGroupRequest.Group group){
				if(!accepts(token)) return;
				detailRequest=null;
				if(!QQGroupRequest.isGroupNumber(group.group_number) || group.link_revision<=0 || !QQGroupSource.validShareUrl(group.share_url)){
					showError(R.string.qq_group_detail_unavailable, true);
					return;
				}
				readPage(token,group,retried);
			}
			@Override public void onError(ErrorResponse error){
				if(!accepts(token)) return;
				detailRequest=null;
				if(QQGroupRequest.isRemoved(error)) showRemoved();
				else showError(R.string.qq_group_detail_unavailable, true);
			}
		}).exec(account);
	}

	private void readPage(int token, QQGroupRequest.Group group, boolean retried){
		PageRead read=new PageRead();
		metadataRead=read;
		metadataExecutor.execute(()->{
			QQGroupSource.Page page=null;
			try{ page=QQGroupSource.readPage(group.share_url, read::register); }
			catch(IOException | RuntimeException ignored){}
			QQGroupSource.Page result=page;
			ui.post(()->{
				if(!accepts(token)) return;
				metadataRead=null;
				String observation=observationFor(result, group.group_number);
				if(result!=null && (!"unavailable".equals(observation) || result.observation.groupNumber==null)
						&& "qun.qq.com".equals(Uri.parse(result.finalUrl).getHost())){
					loadWebPage(result.finalUrl, "available".equals(observation) ? group.group_number : null);
				}else{
					showError(R.string.qq_group_detail_unavailable, true);
				}
				refresh(token,group,observation,retried);
			});
		});
	}

	static String observationFor(@Nullable QQGroupSource.Page page,String number){
		if(page==null || number==null || !number.equals(page.observation.groupNumber)) return "unavailable";
		return switch(page.observation.state){
			case AVAILABLE -> "available";
			case SUSPECTED -> "suspected";
			case UNAVAILABLE -> "unavailable";
		};
	}

	private void refresh(int token, QQGroupRequest.Group group, String observation, boolean retried){
		// The observation is advisory. Only the server may declare a group retired.
		refreshRequest=QQGroupRequest.refresh(groupID, group.link_revision, observation);
		refreshRequest.bindNBWSession(session);
		refreshRequest.setCallback(new Callback<>(){
			@Override public void onSuccess(QQGroupRequest.Group updated){
				if(!accepts(token)) return;
				refreshRequest=null;
				if(updated.link_revision!=group.link_revision || !group.share_url.equals(updated.share_url)) inviteChanged(retried);
			}
			@Override public void onError(ErrorResponse error){
				if(!accepts(token)) return;
				refreshRequest=null;
				if(QQGroupRequest.isRemoved(error)){ showRemoved(); return; }
				if(error instanceof MastodonErrorResponse http && http.httpStatus==409) inviteChanged(retried);
			}
		}).exec(account);
	}

	private void inviteChanged(boolean retried){
		if(!retried) loadDetail(true);
		else showError(R.string.qq_group_detail_unavailable, true);
	}

	@android.annotation.SuppressLint("SetJavaScriptEnabled")
	private void loadWebPage(String url, @Nullable String verifiedNumber){
		if(!QQGroupSource.validShareUrl(url) || !"qun.qq.com".equals(Uri.parse(url).getHost())){
			showError(R.string.qq_group_detail_unavailable, true);
			return;
		}
		try{
			startWebPage(url,verifiedNumber);
		}catch(RuntimeException unavailable){
			showError(R.string.qq_group_detail_unavailable, true);
		}
	}

	@android.annotation.SuppressLint("SetJavaScriptEnabled")
	private void startWebPage(String url, @Nullable String verifiedNumber){
		WebView view=new WebView(webContainer.getContext());
		loadedInvite=url;
		joinUri=QQGroupSource.qqJoinUriForShare(url,verifiedNumber);
		webView=view;
		view.setBackgroundColor(UiUtils.getThemeColor(view.getContext(),R.attr.colorM3Background));
		view.setSaveEnabled(false);
		view.setSaveFromParentEnabled(false);
		WebSettings settings=view.getSettings();
		settings.setJavaScriptEnabled(true);
		settings.setAllowFileAccess(false);
		settings.setAllowContentAccess(false);
		settings.setAllowFileAccessFromFileURLs(false);
		settings.setAllowUniversalAccessFromFileURLs(false);
		settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
		settings.setJavaScriptCanOpenWindowsAutomatically(false);
		settings.setSupportMultipleWindows(false);
		settings.setGeolocationEnabled(false);
		settings.setMediaPlaybackRequiresUserGesture(true);
		settings.setCacheMode(WebSettings.LOAD_NO_CACHE);
		CookieManager.getInstance().setAcceptThirdPartyCookies(view,false);
		view.setWebViewClient(new Client());
		view.setWebChromeClient(new WebChromeClient(){
			@Override public void onPermissionRequest(PermissionRequest request){ request.deny(); }
			@Override public void onGeolocationPermissionsShowPrompt(String origin, GeolocationPermissions.Callback callback){ callback.invoke(origin,false,false); }
			@Override public boolean onShowFileChooser(WebView web, android.webkit.ValueCallback<Uri[]> callback, FileChooserParams params){ callback.onReceiveValue(null); return true; }
		});
		view.setDownloadListener((u,a,d,t,s)->{
			if(view==webView && (pageTimeout!=null || isExpectedPage(u))) showError(R.string.qq_group_detail_unavailable,true);
		});
		String script=headerScript(view);
		if(script!=null && WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT))
			WebViewCompat.addDocumentStartJavaScript(view,script,Set.of("https://qun.qq.com"));
		webContainer.addView(view,new FrameLayout.LayoutParams(-1,-1));
		pageTimeout=()->{
			if(view==webView) showError(R.string.qq_group_detail_unavailable,true);
		};
		ui.postDelayed(pageTimeout,WEB_PAGE_TIMEOUT_MS);
		view.loadUrl(url,Map.of("Cache-Control","no-cache, no-store"));
	}

	private void launchQQ(Uri uri){
		Intent intent=new Intent(Intent.ACTION_VIEW,uri);
		intent.addCategory(Intent.CATEGORY_BROWSABLE);
		intent.setPackage("com.tencent.mobileqq");
		try{ startActivity(intent); }
		catch(ActivityNotFoundException missing){ Toast.makeText(getActivity(),R.string.qq_group_detail_qq_missing,Toast.LENGTH_SHORT).show(); }
		catch(SecurityException refused){ Toast.makeText(getActivity(),R.string.qq_group_detail_qq_failed,Toast.LENGTH_SHORT).show(); }
	}

	static boolean allowsWebRequest(String invite,Uri uri,String method,boolean mainFrame){
		if(invite==null || uri==null) return false;
		if(mainFrame) return "GET".equals(method) && invite.equals(uri.toString());
		return ("GET".equals(method) || "HEAD".equals(method)) && allowedResource(uri);
	}

	private static boolean allowedResource(Uri uri){
		if(!"https".equals(uri.getScheme()) || uri.getUserInfo()!=null || uri.getPort()!=-1) return false;
		String host=uri.getHost();
		return host!=null && (host.equals("qun.qq.com") || host.equals("static-res.qq.com") || host.equals("open.mobile.qq.com")
				|| host.endsWith(".qlogo.cn") || host.endsWith(".gtimg.cn") || host.equals("qq-web.cdn-go.cn") || host.equals("tam.cdn-go.cn"));
	}

	private boolean isExpectedPage(String url){
		String invite=loadedInvite;
		return invite!=null && invite.equals(url);
	}

	private void clearPageTimeout(){
		if(pageTimeout!=null) ui.removeCallbacks(pageTimeout);
		pageTimeout=null;
	}

	private String headerScript(WebView view){
		if(headerScript==null){
			try(InputStream stream=view.getContext().getAssets().open("qq_group_header.js")){
				headerScript=new String(QQGroupSource.readBytes(stream,8192),StandardCharsets.UTF_8);
			}catch(IOException ignored){}
		}
		return headerScript;
	}

	private void showRemoved(){
		cancelPending();
		QQGroupRetirements.record(groupID);
		showError(R.string.qq_group_detail_removed,false);
	}

	private void showError(int text,boolean canRetry){
		destroyWebContent();
		progress.setVisibility(View.GONE);
		errorPanel.setVisibility(View.VISIBLE);
		errorIcon.setVisibility(text==R.string.qq_group_detail_removed ? View.VISIBLE : View.GONE);
		errorText.setText(text);
		retry.setVisibility(canRetry ? View.VISIBLE : View.GONE);
	}

	private void destroyWebContent(){
		clearPageTimeout();
		loadedInvite=null;
		joinUri=null;
		if(openQQ!=null) openQQ.setVisibility(View.GONE);
		WebView old=webView;
		webView=null;
		if(old==null) return;
		if(old.getParent() instanceof ViewGroup parent) parent.removeView(old);
		old.destroy();
	}

	private void cancelPending(){
		generation++;
		if(detailRequest!=null){ detailRequest.cancel(); detailRequest=null; }
		if(refreshRequest!=null){ refreshRequest.cancel(); refreshRequest=null; }
		if(metadataRead!=null){ metadataRead.cancel(); metadataRead=null; }
	}

	private void finish(){
		cancelPending();
		destroyWebContent();
		if(isAdded()) Nav.finish(this);
	}

	@Override public void onDestroyView(){
		cancelPending();
		if(gateSubscription!=null){ gateSubscription.cancel(); gateSubscription=null; }
		if(accountPreferences!=null){ accountPreferences.unregisterOnSharedPreferenceChangeListener(accountListener); accountPreferences=null; }
		destroyWebContent();
		metadataExecutor.shutdownNow();
		metadataExecutor=null;
		webContainer=null;
		openQQ=null;
		super.onDestroyView();
	}

	private static final class PageRead{
		private final AtomicReference<Call> call=new AtomicReference<>();
		private volatile boolean cancelled;
		void register(Call request){ call.set(request); if(cancelled) request.cancel(); }
		void cancel(){ cancelled=true; Call request=call.get(); if(request!=null) request.cancel(); }
	}

	private final class Client extends WebViewClient{
		@Override public boolean shouldOverrideUrlLoading(WebView view,WebResourceRequest request){
			return view!=webView || !currentSession() || !request.isForMainFrame()
					|| !"GET".equals(request.getMethod()) || !isExpectedPage(request.getUrl().toString());
		}
		@Override public WebResourceResponse shouldInterceptRequest(WebView view,WebResourceRequest request){
			if(view==webView && allowsWebRequest(loadedInvite,request.getUrl(),request.getMethod(),request.isForMainFrame())) return null;
			return new WebResourceResponse("text/plain","UTF-8",403,"Blocked",Map.of("Cache-Control","no-store"),new ByteArrayInputStream(new byte[0]));
		}
		@Override public void onPageStarted(WebView view,String url,Bitmap favicon){
			if(view==webView && (!currentSession() || !isExpectedPage(url))) showError(R.string.qq_group_detail_unavailable,true);
		}
		@Override public void onPageFinished(WebView view,String url){
			if(view!=webView || !isExpectedPage(url)) return;
			if(!currentSession()){ finish(); return; }
			String script=headerScript(view);
			if(script!=null) view.evaluateJavascript(script,null);
			clearPageTimeout();
			progress.setVisibility(View.GONE);
			openQQ.setVisibility(joinUri==null ? View.GONE : View.VISIBLE);
		}
		@Override public void onReceivedError(WebView view,WebResourceRequest request,WebResourceError error){
			if(view==webView && request.isForMainFrame()) showError(R.string.qq_group_detail_unavailable,true);
		}
		@Override public void onReceivedHttpError(WebView view,WebResourceRequest request,WebResourceResponse response){
			if(view==webView && request.isForMainFrame()) showError(R.string.qq_group_detail_unavailable,true);
		}
		@Override public void onReceivedSslError(WebView view,SslErrorHandler handler,android.net.http.SslError error){
			handler.cancel();
			if(view==webView && isExpectedPage(error.getUrl())) showError(R.string.qq_group_detail_unavailable,true);
		}
		@Override public boolean onRenderProcessGone(WebView view,RenderProcessGoneDetail detail){
			if(view==webView) showError(R.string.qq_group_detail_unavailable,true);
			return true;
		}
	}
}
