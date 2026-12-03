package org.joinmastodon.android;

import android.app.Activity;
import android.app.Dialog;
import android.content.ComponentName;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.os.Build;
import android.util.Pair;
import android.view.Window;
import android.window.OnBackInvokedCallback;

import org.robolectric.RuntimeEnvironment;
import org.robolectric.shadow.api.Shadow;
import org.robolectric.shadows.ShadowPackageManager;
import org.robolectric.util.ReflectionHelpers;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;

/** Drives committed Back on the selected window. Real gesture/focus/IME routing still needs a device. */
@SuppressWarnings("deprecation")
public final class ActivityBackTestSupport{
	private ActivityBackTestSupport(){}

	/** Simulate manifest opt-in in the sandbox before creating the target window. */
	@SafeVarargs public static void enablePlatformBack(Class<? extends Activity>... activities){
		if(Build.VERSION.SDK_INT<33) return;
		var application=RuntimeEnvironment.getApplication();
		enableAppFlag(application.getApplicationInfo());
		ShadowPackageManager pm=Shadow.extract(application.getPackageManager());
		for(var type:activities){
			var name=new ComponentName(application,type);
			ActivityInfo info=pm.addActivityIfNotPresent(name);
			if(info.applicationInfo==null) info.applicationInfo=new ApplicationInfo(application.getApplicationInfo());
			enableAppFlag(info.applicationInfo);
			if(Build.VERSION.SDK_INT>=34){
				int flags=ReflectionHelpers.getField(info,"privateFlags");
				int enable=ReflectionHelpers.getStaticField(ActivityInfo.class,"PRIVATE_FLAG_ENABLE_ON_BACK_INVOKED_CALLBACK");
				int disable=ReflectionHelpers.getStaticField(ActivityInfo.class,"PRIVATE_FLAG_DISABLE_ON_BACK_INVOKED_CALLBACK");
				ReflectionHelpers.setField(info,"privateFlags",(flags & ~disable) | enable);
			}
			pm.addOrUpdateActivity(info);
		}
	}

	private static void enableAppFlag(ApplicationInfo info){
		int oldFlags=ReflectionHelpers.getField(info,"privateFlagsExt");
		int backFlag=ReflectionHelpers.getStaticField(ApplicationInfo.class,"PRIVATE_FLAG_EXT_ENABLE_ON_BACK_INVOKED_CALLBACK");
		ReflectionHelpers.setField(info,"privateFlagsExt",oldFlags | backFlag);
	}

	public static void commit(Activity activity){
		if(Build.VERSION.SDK_INT>=33) Api33.commit(activity.getWindow(), true);
		else activity.onBackPressed();
	}

	public static void commit(Dialog dialog){
		if(Build.VERSION.SDK_INT>=33) Api33.commit(dialog.getWindow(), false);
		else dialog.onBackPressed();
	}

	private static final class Api33{
		static void commit(Window window, boolean appCallback){
			var proxy=window.getOnBackInvokedDispatcher();
			Object dispatcher=ReflectionHelpers.getField(proxy,"mActualDispatcher");
			if(dispatcher!=null){
				OnBackInvokedCallback top=ReflectionHelpers.callInstanceMethod(dispatcher,"getTopCallback");
				assertNotNull("No Back callback registered in the attached window",top);
				if(appCallback){
					java.util.Map<OnBackInvokedCallback,Integer> registered=ReflectionHelpers.getField(dispatcher,"mAllCallbacks");
					assertEquals(Integer.valueOf(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT),registered.get(top));
				}
				top.onBackInvoked();
				return;
			}
			List<Pair<OnBackInvokedCallback,Integer>> callbacks=ReflectionHelpers.getField(proxy,"mCallbacks");
			Pair<OnBackInvokedCallback,Integer> top=null;
			for(var entry:callbacks) if(top==null || entry.second>=top.second) top=entry;
			assertNotNull("No Back callback registered for this window",top);
			if(appCallback) assertEquals(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT,top.second.intValue());
			top.first.onBackInvoked();
		}
	}
}
