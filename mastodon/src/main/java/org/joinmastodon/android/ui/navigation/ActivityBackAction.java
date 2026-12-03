package org.joinmastodon.android.ui.navigation;

import android.app.Activity;
import android.os.Build;
import android.window.OnBackInvokedCallback;
import android.window.OnBackInvokedDispatcher;

import androidx.annotation.DoNotInline;
import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;

/** A committed Back action for a standalone platform Activity, not for its dialogs or IME. */
public final class ActivityBackAction{
	private ActivityBackAction(){}

	/** Register from onCreate and run the returned cleanup in onDestroy. Keep the legacy override for opt-out and older devices. */
	@Nullable public static Runnable register(Activity activity, Runnable onBack){
		if(Build.VERSION.SDK_INT>=Build.VERSION_CODES.TIRAMISU) return Api33.register(activity, onBack);
		return null;
	}

	@RequiresApi(Build.VERSION_CODES.TIRAMISU)
	private static final class Api33{
		@DoNotInline static Runnable register(Activity activity, Runnable onBack){
			OnBackInvokedDispatcher dispatcher=activity.getOnBackInvokedDispatcher();
			OnBackInvokedCallback callback=()->{
				if(!activity.isFinishing() && !activity.isDestroyed()) onBack.run();
			};
			// The focused dialog/window and the IME retain their own Back handling.
			dispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, callback);
			return ()->dispatcher.unregisterOnBackInvokedCallback(callback);
		}
	}
}
