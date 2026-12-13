package org.joinmastodon.android;

import android.annotation.SuppressLint;
import android.app.ActivityManager;
import android.app.Application;
import android.content.Context;
import android.content.res.Configuration;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.util.Log;
import android.webkit.WebView;

import org.joinmastodon.android.api.PushSubscriptionManager;
import org.joinmastodon.android.api.session.AccountSession;
import org.joinmastodon.android.api.session.AccountSessionManager;
import org.joinmastodon.android.novel.NovelAccountCleanupWorker;
import org.joinmastodon.android.novel.upload.NovelUploadWorker;
import org.joinmastodon.android.novel.sync.NovelSyncWorker;
import org.joinmastodon.android.ui.utils.UiUtils;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import cn.jiguang.api.utils.JCollectionAuth;
import cn.jpush.android.api.JPushInterface;
import me.grishka.appkit.imageloader.ImageCache;
import me.grishka.appkit.utils.NetworkUtils;
import me.grishka.appkit.utils.V;

public class MastodonApp extends Application{
	private static final String TAG = "MastodonApp";
	private static final File PROCESS_CMDLINE=new File("/proc/self/cmdline");

	@SuppressLint("StaticFieldLeak") // it's not a leak
	public static Context context;
	private final Handler startupHandler=new Handler(Looper.getMainLooper());
	private final Runnable startupFallback=()->scheduleDeferredStartupWork(false);
	private boolean mainProcess, deferredWorkScheduled;

	@Override
	protected void attachBaseContext(Context base){
		super.attachBaseContext(org.joinmastodon.android.ui.utils.AppLanguageManager.wrap(base));
	}

	@Override
	public void onCreate(){
		super.onCreate();
		org.joinmastodon.android.ui.utils.AppLanguageManager.install(this);
		context=getApplicationContext();
		org.joinmastodon.android.api.ServiceResourcePause.install(this);
		String processName=getCurrentProcessName(this);
		if(BuildConfig.DEBUG && getPackageName().equals(processName)){
			WebView.setWebContentsDebuggingEnabled(true);
		}
		V.setApplicationContext(context);
		ImageCache.Parameters params=new ImageCache.Parameters();
		params.diskCacheSize=100*1024*1024;
		params.maxMemoryCacheSize=64*1024*1024;
		ImageCache.setParams(params);
		ImageCache.registerDownloader(new org.joinmastodon.android.ui.utils.NBWAvatarImageDownloader(ImageCache.getInstance(context), context));
		ImageCache.registerDownloader(0,new org.joinmastodon.android.ui.utils.NBWMediaImageDownloader());
		ImageCache.registerDownloader(0,new org.joinmastodon.android.ui.utils.ContentMediaImageDownloader());
		ImageCache.registerDownloader(0,new org.joinmastodon.android.ui.utils.QQGroupAvatarImageDownloader());
		NetworkUtils.setUserAgent("MastodonAndroid/"+BuildConfig.VERSION_NAME);
		UiUtils.updateLocalizedDateFormatters(context);

		GlobalUserPreferences.load();
		mainProcess=isMainProcess(getPackageName(), processName);
		if(mainProcess){
			org.joinmastodon.android.security.AppSecurity.install(this);
			ContentAccessGate.install(this);
			// A receiver/service may start the process without any Activity to report a frame.
			startupHandler.postDelayed(startupFallback, 6500);
		}else startupHandler.postDelayed(this::initPush,1200);
	}

	void scheduleDeferredStartupWork(boolean firstFrame){
		if(!mainProcess || deferredWorkScheduled) return;
		deferredWorkScheduled=true;
		startupHandler.removeCallbacks(startupFallback);
		startupHandler.postDelayed(this::initPush,firstFrame ? 350 : 0);
		startupHandler.postDelayed(()->{
			NovelAccountCleanupWorker.enqueuePending(context);
			AccountSessionManager accounts=AccountSessionManager.getInstance();
			List<AccountSession> sessions=accounts.getLoggedInAccounts();
			NovelSyncWorker.enqueueOnStartup(context,accounts.getLastActiveAccount(),sessions);
			for(AccountSession session:sessions){
				NovelUploadWorker.enqueuePending(context,session.getID());
			}
		},firstFrame ? 1100 : 750);
	}

	private void initPush(){
		// 初始化极光推送
		JPushInterface.setDebugMode(BuildConfig.DEBUG);
		JCollectionAuth.setAuth(this, true);
		JPushInterface.init(this);
		// 设置 JPush 通知通道为 HIGH 以显示 heads-up 横幅
		try{
			android.app.NotificationManager nm=getSystemService(android.app.NotificationManager.class);
			if(nm!=null && android.os.Build.VERSION.SDK_INT>=android.os.Build.VERSION_CODES.O){
				// v2 渠道：NotificationChannel 的 importance/声音/震动一经创建不可修改，
				// 旧 jpush_high 在部分设备上被系统初始限制后无法恢复，换新 ID 以重置为 HIGH 默认（横幅+声音+震动+锁屏）
				nm.deleteNotificationChannel("jpush_high");
				android.app.NotificationChannel ch=new android.app.NotificationChannel("jpush_high_v2", getString(R.string.general_push_channel), android.app.NotificationManager.IMPORTANCE_HIGH);
				ch.setDescription(getString(R.string.general_push_channel_description));
				ch.enableVibration(true);
				ch.enableLights(true);
				ch.setLockscreenVisibility(android.app.Notification.VISIBILITY_PUBLIC);
				nm.createNotificationChannel(ch);
			}
		}catch(Exception e){
			Log.e(TAG, "Failed to create JPush HIGH channel", e);
		}
		Log.i(TAG, "JPush initialized");
		try{
			PushSubscriptionManager.tryRegisterFCM();
		}catch(Throwable t){
			// Token registration can retry later without blocking the home screen.
		}
	}

	static boolean isMainProcess(String packageName, String processName){
		return packageName.equals(processName);
	}

	public static String getCurrentProcessName(Context context){
		return getCurrentProcessName(context, PROCESS_CMDLINE);
	}

	static String getCurrentProcessName(Context context, File cmdlineFile){
		if(Build.VERSION.SDK_INT>=Build.VERSION_CODES.P){
			String name=Application.getProcessName();
			if(name!=null) return name;
		}
		ActivityManager manager=context.getSystemService(ActivityManager.class);
		List<ActivityManager.RunningAppProcessInfo> processes=manager==null ? null : manager.getRunningAppProcesses();
		if(processes!=null){
			int pid=Process.myPid();
			for(ActivityManager.RunningAppProcessInfo process:processes){
				if(process.pid==pid && process.processName!=null && !process.processName.isEmpty())
					return process.processName;
			}
		}
		if(Build.VERSION.SDK_INT>=Build.VERSION_CODES.P) return null;

		// On O/O_MR1 an incomplete ActivityManager list does not identify this process.
		// Use argv[0] from our own process; a missing or truncated value is still unknown.
		try(InputStream cmdline=new BufferedInputStream(new FileInputStream(cmdlineFile))){
			byte[] name=new byte[256];
			int length=0, value;
			while((value=cmdline.read())>0){
				if(length==name.length) return null;
				name[length++]=(byte)value;
			}
			return value==0 && length>0 ? new String(name, 0, length, StandardCharsets.UTF_8) : null;
		}catch(IOException | SecurityException ignored){
			return null;
		}
	}

	@Override
	public void onConfigurationChanged(Configuration newConfig){
		super.onConfigurationChanged(newConfig);
		org.joinmastodon.android.ui.utils.AppLanguageManager.onConfigurationChanged(this);
		UiUtils.updateLocalizedDateFormatters(context);
	}
}
