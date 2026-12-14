package org.joinmastodon.android.fragments;

import android.annotation.SuppressLint;
import android.app.AlertDialog;
import android.app.Fragment;
import android.app.NotificationManager;
import android.app.assist.AssistContent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.WindowInsets;
import android.view.Gravity;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.squareup.otto.Subscribe;

import org.joinmastodon.android.BuildConfig;
import org.joinmastodon.android.E;
import org.joinmastodon.android.GlobalUserPreferences;
import org.joinmastodon.android.GlobalUserPreferences.LiquidGlassStyle;
import org.joinmastodon.android.PushNotificationReceiver;
import org.joinmastodon.android.R;
import org.joinmastodon.android.api.requests.notifications.GetNotificationsV1;
import org.joinmastodon.android.api.requests.notifications.GetUnreadNotificationsCount;
import org.joinmastodon.android.api.session.AccountSession;
import org.joinmastodon.android.api.session.AccountSessionManager;
import org.joinmastodon.android.api.session.ContentAccessCoordinator;
import org.joinmastodon.android.api.session.NBWForumOptionsRepository;
import org.joinmastodon.android.events.NotificationsMarkerUpdatedEvent;
import org.joinmastodon.android.events.StatusDisplaySettingsChangedEvent;
import org.joinmastodon.android.chat.ui.ConversationsFragment;
import org.joinmastodon.android.fragments.diapers.DiaperListFragment;
import org.joinmastodon.android.fragments.discover.FriendMapFragment;
import org.joinmastodon.android.fragments.onboarding.OnboardingFollowSuggestionsFragment;
import org.joinmastodon.android.model.Account;
import org.joinmastodon.android.model.Instance;
import org.joinmastodon.android.model.Notification;
import org.joinmastodon.android.model.NotificationType;
import org.joinmastodon.android.security.AppSecurity;
import org.joinmastodon.android.ui.M3AlertDialogBuilder;
import org.joinmastodon.android.ui.glass.hyperos.NativeGlassBackdrop;
import org.joinmastodon.android.ui.sheets.LocationPermissionSheet;
import org.joinmastodon.android.ui.utils.LocationUtils;
import org.joinmastodon.android.ui.utils.OemUtils;
import org.joinmastodon.android.ui.OutlineProviders;
import org.joinmastodon.android.ui.compose.navigation.HomeLiquidNavigationController;
import org.joinmastodon.android.ui.compose.navigation.HomeLiquidToolbarController;
import org.joinmastodon.android.ui.compose.navigation.HomeToolbarComposeMenuItem;
import org.joinmastodon.android.ui.sheets.AccountSwitcherSheet;
import org.joinmastodon.android.ui.utils.UiUtils;
import org.joinmastodon.android.ui.map.MapGlassPolicy;
import org.joinmastodon.android.ui.views.BackdropCaptureFrameLayout;
import org.joinmastodon.android.ui.views.TabBar;
import org.joinmastodon.android.utils.ObjectIdComparator;
import org.parceler.Parcels;

import static org.joinmastodon.android.ui.compose.navigation.HomeLiquidToolbarModelKt.homeToolbarCaptureHeightDp;
import static org.joinmastodon.android.ui.glass.coloros.ColorOsThemeKt.colorOsGlassUnderlay;
import static org.joinmastodon.android.ui.glass.hyperos.HyperOsGlassThemeKt.hyperOsGlassUnderlay;

import top.yukonga.miuix.kmp.icon.MiuixIcons;

import static top.yukonga.miuix.kmp.icon.extended.ContactsBookKt.getContactsBook;
import static top.yukonga.miuix.kmp.icon.extended.NotesKt.getNotes;
import static top.yukonga.miuix.kmp.icon.extended.ImageKt.getImage;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;

import androidx.annotation.IdRes;
import androidx.annotation.Nullable;
import me.grishka.appkit.FragmentStackActivity;
import me.grishka.appkit.Nav;
import me.grishka.appkit.api.Callback;
import me.grishka.appkit.api.ErrorResponse;
import me.grishka.appkit.fragments.AppKitFragment;
import me.grishka.appkit.fragments.LoaderFragment;
import me.grishka.appkit.imageloader.ViewImageLoader;
import me.grishka.appkit.imageloader.requests.UrlImageLoaderRequest;
import me.grishka.appkit.utils.V;
import me.grishka.appkit.views.FragmentRootLinearLayout;

public class HomeFragment extends AppKitFragment implements AssistContentProviderFragment, HasAccountID {
	private static final String DIAPER_FEATURE_VERSION="2.3.0";
	private static final String DIAPER_FEATURE_SEEN_KEY="diaperFeatureSeen_"+DIAPER_FEATURE_VERSION;
	private static final String FEATURE_DIALOG_SEEN_KEY="featureDialogSeen_"+DIAPER_FEATURE_VERSION;
	private FragmentRootLinearLayout content;
	private HomeTabFragment homeTabFragment;
	private ConversationsFragment conversationsFragment;
	private FriendMapFragment friendMapFragment;
	private ProfileFragment profileFragment;
	private DiaperListFragment diaperListFragment;
	private BackdropCaptureFrameLayout fragmentContainer;
	private FrameLayout navigationHost;
	private FrameLayout toolbarHost;
	private TabBar tabBar;
	private View tabBarWrap;
	private ImageView tabBarAvatar;
	private HomeLiquidNavigationController liquidNavigationController;
	private FriendMapFragment navigationBackdropFragment;
	private HomeLiquidNavigationController navigationBackdropController;
	private HomeLiquidToolbarController liquidToolbarController;
	private int bottomSystemInset;
	private int topSystemInset;
	private boolean liquidToolbarMenuOpen;
	private boolean liquidHardwareVerified;
	private boolean liquidCaptureStarted;
	private LiquidGlassStyle liquidStyle;
	private NativeGlassBackdrop hardwareBackdrop;
	private ContentAccessCoordinator.Cancelable glassAccessObserver;
	private NBWForumOptionsRepository.Cancelable glassNbwObserver;
	private boolean parentActive;
	private Runnable liquidStartupRunnable;
	private View.OnAttachStateChangeListener liquidAttachListener;
	@IdRes
	private int currentTab=R.id.tab_home;
	private TextView notificationsBadge;
	private TextView diaperNewFeatureBadge;
	private String unreadNotificationsBadgeText;
	private boolean diaperFeatureBadgeVisible;
	private AlertDialog featureDialog;
	private AlertDialog autoStartGuideDialog;

	private String accountID;

	@Override
	public void onCreate(Bundle savedInstanceState){
		super.onCreate(savedInstanceState);
		accountID=getArguments().getString("account");
		setTitle(R.string.app_name);

		if(Build.VERSION.SDK_INT>=Build.VERSION_CODES.N)
			setRetainInstance(true);

		if(savedInstanceState==null){
			Bundle args=new Bundle();
			args.putString("account", accountID);
			homeTabFragment=new HomeTabFragment();
			homeTabFragment.setArguments(args);
			args=new Bundle(args);
			args.putBoolean("noAutoLoad", true);
			conversationsFragment=new ConversationsFragment();
			conversationsFragment.setArguments(args);
			friendMapFragment=createEmbeddedFriendMapFragment();
			args=new Bundle(args);
			diaperListFragment=new DiaperListFragment();
			diaperListFragment.setArguments(args);
			args=new Bundle(args);
			args.putParcelable("profileAccount", Parcels.wrap(AccountSessionManager.getInstance().getAccount(accountID).self));
			args.putBoolean("noAutoLoad", true);
			profileFragment=new ProfileFragment();
			profileFragment.setArguments(args);
		}

		E.register(this);
	}

	private FriendMapFragment createEmbeddedFriendMapFragment(){
		Bundle args=new Bundle();
		args.putString("account", accountID);
		args.putBoolean("__is_tab", true);
		args.putBoolean("noAutoLoad", true);
		args.putBoolean("hidden", true);
		FriendMapFragment fragment=new FriendMapFragment();
		fragment.setArguments(args);
		fragment.setTabVisible(false);
		fragment.setNavigationInsets(topSystemInset, navigationHost==null ? 0 : navigationHost.getHeight());
		return fragment;
	}

	@Override
	public void onDestroy(){
		super.onDestroy();
		E.unregister(this);
	}

	@Override
	public void onDestroyView(){
		parentActive=false;
		updateMapTabVisibility();
		cancelLiquidStartup();
		stopLiquidCapture();
		if(content!=null && liquidAttachListener!=null)
			content.removeOnAttachStateChangeListener(liquidAttachListener);
		liquidAttachListener=null;
		liquidHardwareVerified=false;
		disposeLiquidNavigation();
		disposeLiquidToolbar();
		if(homeTabFragment!=null)
			homeTabFragment.setLiquidToolbarController(null);
		if(featureDialog!=null){
			featureDialog.dismiss();
			featureDialog=null;
		}
		if(autoStartGuideDialog!=null){
			autoStartGuideDialog.dismiss();
			autoStartGuideDialog=null;
		}
		content=null;
		navigationHost=null;
		toolbarHost=null;
		fragmentContainer=null;
		tabBar=null;
		tabBarWrap=null;
		tabBarAvatar=null;
		notificationsBadge=null;
		diaperNewFeatureBadge=null;
		super.onDestroyView();
	}

	@Nullable
	@Override
	public View onCreateView(LayoutInflater inflater, @Nullable ViewGroup container, Bundle savedInstanceState){
		content=new FragmentRootLinearLayout(getActivity());
		content.setOrientation(LinearLayout.VERTICAL);
		FrameLayout homeLayout=new FrameLayout(getActivity());
		content.addView(homeLayout, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

		fragmentContainer=new BackdropCaptureFrameLayout(getActivity());
		fragmentContainer.setId(me.grishka.appkit.R.id.fragment_wrap);
		homeLayout.addView(fragmentContainer, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

		toolbarHost=new FrameLayout(getActivity());
		FrameLayout.LayoutParams toolbarLayoutParams=new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.TOP);
		homeLayout.addView(toolbarHost, toolbarLayoutParams);

		navigationHost=new FrameLayout(getActivity());
		FrameLayout.LayoutParams navigationLayoutParams=new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
		homeLayout.addView(navigationHost, navigationLayoutParams);
		navigationHost.addOnLayoutChangeListener((v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom)->{
			if(fragmentContainer!=null)
				updateCaptureHeights();
			updateMapNavigationInsets();
		});
		liquidAttachListener=new View.OnAttachStateChangeListener(){
			@Override
			public void onViewAttachedToWindow(View view){
				if(!GlobalUserPreferences.isIosLiquidNavigationEnabled())
					restoreClassicNavigation();
				else
					scheduleLiquidStartup();
			}

			@Override
			public void onViewDetachedFromWindow(View view){
				cancelLiquidStartup();
				stopLiquidCapture();
				clearNavigationMapSource();
				liquidHardwareVerified=false;
			}
		};
		content.addOnAttachStateChangeListener(liquidAttachListener);
		createNavigationBar(inflater);
		if(savedInstanceState==null)
			createLiquidToolbar();

		if(savedInstanceState==null){
			getChildFragmentManager().beginTransaction()
					.add(me.grishka.appkit.R.id.fragment_wrap, homeTabFragment)
					.add(me.grishka.appkit.R.id.fragment_wrap, conversationsFragment).hide(conversationsFragment)
					.add(me.grishka.appkit.R.id.fragment_wrap, friendMapFragment, "friendMapFragment").hide(friendMapFragment)
					.add(me.grishka.appkit.R.id.fragment_wrap, diaperListFragment).hide(diaperListFragment)
					.add(me.grishka.appkit.R.id.fragment_wrap, profileFragment).hide(profileFragment)
					.commitNow();
			updateMapTabVisibility();

			String defaultTab=getArguments().getString("tab");
			if("notifications".equals(defaultTab)){
				fragmentContainer.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener(){
					@Override
					public boolean onPreDraw(){
						fragmentContainer.getViewTreeObserver().removeOnPreDrawListener(this);
						Bundle args=new Bundle();
						args.putString("account", accountID);
						Nav.go(getActivity(), NotificationsListFragment.class, args);
						return true;
					}
				});
			}
		}
		selectTabInNavigation(currentTab);

		return content;
	}

	@Override
	public void onViewStateRestored(Bundle savedInstanceState){
		super.onViewStateRestored(savedInstanceState);

		if(savedInstanceState==null)
			return;
		homeTabFragment=(HomeTabFragment) restoreChildFragment(savedInstanceState, "homeTabFragment");
		conversationsFragment=(ConversationsFragment) restoreChildFragment(savedInstanceState, "conversationsFragment");
		friendMapFragment=(FriendMapFragment) restoreChildFragment(savedInstanceState, "friendMapFragment");
		if(friendMapFragment==null && getChildFragmentManager().findFragmentByTag("friendMapFragment") instanceof FriendMapFragment restoredMap)
			friendMapFragment=restoredMap;
		if(friendMapFragment==null)
			friendMapFragment=createEmbeddedFriendMapFragment();
		else
			friendMapFragment.setTabVisible(false);
		diaperListFragment=(DiaperListFragment) restoreChildFragment(savedInstanceState, "diaperListFragment");
		profileFragment=(ProfileFragment) restoreChildFragment(savedInstanceState, "profileFragment");
		Fragment legacySearch=restoreChildFragment(savedInstanceState, "searchFragment");
		Fragment legacyFriend=restoreChildFragment(savedInstanceState, "friendRequestFragment");
		if(conversationsFragment==null){
			Bundle args=new Bundle();
			args.putString("account", accountID);
			args.putBoolean("noAutoLoad", true);
			conversationsFragment=new ConversationsFragment();
			conversationsFragment.setArguments(args);
		}
		currentTab=normalizeTab(savedInstanceState.getInt("selectedTab", R.id.tab_home));
		android.app.FragmentTransaction transaction=getChildFragmentManager().beginTransaction();
		if(!conversationsFragment.isAdded())
			transaction.add(me.grishka.appkit.R.id.fragment_wrap, conversationsFragment);
		if(!friendMapFragment.isAdded())
			transaction.add(me.grishka.appkit.R.id.fragment_wrap, friendMapFragment, "friendMapFragment");
		if(legacySearch!=null && legacySearch.isAdded())
			transaction.remove(legacySearch);
		if(legacyFriend!=null && legacyFriend.isAdded())
			transaction.remove(legacyFriend);
		Fragment current=fragmentForTab(currentTab);
		transaction.hide(homeTabFragment)
				.hide(conversationsFragment)
				.hide(friendMapFragment)
				.hide(diaperListFragment)
				.hide(profileFragment)
				.show(current)
				.runOnCommit(this::updateMapTabVisibility)
				.commit();
		updateMapNavigationInsets();
		createLiquidToolbar();
		selectTabInNavigation(currentTab);
		updateLiquidToolbarVisibility();
		scheduleLiquidStartup();
		maybeTriggerLoading(current);
	}

	@Override
	protected void onHidden(){
		parentActive=false;
		if(usesHardwareGlass()) stopLiquidCapture();
		updateMapTabVisibility();
		super.onHidden();
	}

	@Override
	public void onHiddenChanged(boolean hidden){
		super.onHiddenChanged(hidden);
		parentActive=!hidden && isResumed();
		Fragment current=fragmentForTab(currentTab);
		if(current!=null && current!=friendMapFragment)
			current.onHiddenChanged(hidden);
		updateMapTabVisibility();
	}

	@Override
	public void onResume(){
		super.onResume();
		updateMapTabVisibility();
	}

	@Override
	public void onPause(){
		parentActive=false;
		updateMapTabVisibility();
		super.onPause();
	}

	@Override
	public boolean wantsLightStatusBar(){
		return !UiUtils.isDarkTheme();
	}

	@Override
	public boolean wantsLightNavigationBar(){
		return !UiUtils.isDarkTheme();
	}

	@Override
	public void onApplyWindowInsets(WindowInsets insets){
		bottomSystemInset=insets.getSystemWindowInsetBottom();
		topSystemInset=insets.getSystemWindowInsetTop();
		applyNavigationBottomInset();
		applyLiquidToolbarInsets();
		super.onApplyWindowInsets(insets.replaceSystemWindowInsets(insets.getSystemWindowInsetLeft(), 0, insets.getSystemWindowInsetRight(), 0));
		updateMapNavigationInsets();
		WindowInsets topOnlyInsets=insets.replaceSystemWindowInsets(0, insets.getSystemWindowInsetTop(), 0, 0);
		homeTabFragment.onApplyWindowInsets(topOnlyInsets);
		conversationsFragment.onApplyWindowInsets(topOnlyInsets);
		diaperListFragment.onApplyWindowInsets(topOnlyInsets);
		profileFragment.onApplyWindowInsets(topOnlyInsets);
	}

	private static int normalizeTab(@IdRes int tab){
		if(tab==R.id.tab_search)
			return R.id.tab_messages;
		if(tab==R.id.tab_friend_request)
			return R.id.tab_home;
		if(tab==R.id.tab_home || tab==R.id.tab_messages || tab==R.id.tab_map || tab==R.id.tab_diaper || tab==R.id.tab_profile)
			return tab;
		return R.id.tab_home;
	}

	private Fragment restoreChildFragment(Bundle state, String key){
		try{
			return getChildFragmentManager().getFragment(state, key);
		}catch(Exception ignored){
			return null;
		}
	}

	private Fragment fragmentForTab(@IdRes int tab){
		tab=normalizeTab(tab);
		if(tab==R.id.tab_home){
			return homeTabFragment;
		}else if(tab==R.id.tab_messages){
			return conversationsFragment;
		}else if(tab==R.id.tab_map){
			return friendMapFragment;
		}else if(tab==R.id.tab_diaper){
			return diaperListFragment;
		}else{
			return profileFragment;
		}
	}

	public HomeTimelineFragment startupTimeline(){
		return currentTab==R.id.tab_home && homeTabFragment!=null && homeTabFragment.getView()!=null
				&& homeTabFragment.getCurrentFragment() instanceof HomeTimelineFragment timeline ? timeline : null;
	}

	/** Local readiness only: the active pane and navigation have a measured frame. */
	public boolean hasStartupContentFrame(){
		Fragment selected=fragmentForTab(currentTab);
		View pane=selected==null ? null : selected.getView();
		return pane!=null && pane.isShown() && pane.getWidth()>0 && pane.getHeight()>0
				&& navigationHost!=null && navigationHost.getWidth()>0;
	}

	public void setCurrentTab(@IdRes int tab){
		tab=normalizeTab(tab);
		if(tab==currentTab)
			return;
		selectTabInNavigation(tab);
		onTabSelected(tab);
	}

	private void onTabSelected(@IdRes int tab){
		tab=normalizeTab(tab);
		Fragment newFragment=fragmentForTab(tab);
		if(tab==R.id.tab_diaper)
			markDiaperFeatureSeen();

		if(tab==currentTab){
			if(newFragment instanceof ScrollableToTop scrollable)
				scrollable.scrollToTop();
			return;
		}

		if(friendMapFragment!=null)
			friendMapFragment.setTabVisible(false);
		getChildFragmentManager()
			.beginTransaction()
			.hide(fragmentForTab(currentTab))
			.show(newFragment)
			.commitNow();
		currentTab=tab;
		if(usesHardwareGlass()){
			selectTabInNavigation(tab);
			resetHardwareGlass();
			updateHardwareGlassSource();
		}
		updateMapTabVisibility();
		maybeTriggerLoading(newFragment);
		updateLiquidToolbarVisibility();
		((FragmentStackActivity)getActivity()).invalidateSystemBarColors(this);
	}

	private void updateDiaperNewFeatureBadge(){
		String version=BuildConfig.VERSION_NAME.split("-", 2)[0];
		diaperFeatureBadgeVisible=DIAPER_FEATURE_VERSION.equals(version)
				&& !GlobalUserPreferences.getPrefs().getBoolean(DIAPER_FEATURE_SEEN_KEY, false);
		if(liquidNavigationController!=null)
			liquidNavigationController.setDiaperBadgeVisible(diaperFeatureBadgeVisible);
		else if(diaperNewFeatureBadge!=null)
			diaperNewFeatureBadge.setVisibility(diaperFeatureBadgeVisible ? View.VISIBLE : View.GONE);
	}

	private void markDiaperFeatureSeen(){
		if(!diaperFeatureBadgeVisible)
			return;
		GlobalUserPreferences.getPrefs().edit().putBoolean(DIAPER_FEATURE_SEEN_KEY, true).apply();
		diaperFeatureBadgeVisible=false;
		if(liquidNavigationController!=null)
			liquidNavigationController.setDiaperBadgeVisible(false);
		else if(diaperNewFeatureBadge!=null)
			diaperNewFeatureBadge.setVisibility(View.GONE);
	}

	private void maybeTriggerLoading(Fragment newFragment){
		if(newFragment instanceof FriendMapFragment){
			updateMapTabVisibility();
		}else if(newFragment instanceof LoaderFragment lf){
			if(!lf.loaded && !lf.dataLoading)
				lf.loadData();
		}else if(newFragment instanceof ConversationsFragment){
			((ConversationsFragment) newFragment).loadData();
		}
	}

	private boolean onTabLongClick(@IdRes int tab){
		tab=normalizeTab(tab);
		if(tab==R.id.tab_profile){
			ArrayList<String> options=new ArrayList<>();
			for(AccountSession session:AccountSessionManager.getInstance().getLoggedInAccounts()){
				options.add(session.self.displayName+"\n("+session.self.username+"@"+session.domain+")");
			}
			new AccountSwitcherSheet(getActivity(), this).show();
			return true;
		}
		return false;
	}

	@Override
	public void onSaveInstanceState(Bundle outState){
		super.onSaveInstanceState(outState);
		outState.putInt("selectedTab", normalizeTab(currentTab));

		// MOSHIDON: we use the isAdded because of user themes
		if (homeTabFragment.isAdded()) getChildFragmentManager().putFragment(outState, "homeTabFragment", homeTabFragment);

		if (conversationsFragment.isAdded()) getChildFragmentManager().putFragment(outState, "conversationsFragment", conversationsFragment);

		if (friendMapFragment!=null && friendMapFragment.isAdded()) getChildFragmentManager().putFragment(outState, "friendMapFragment", friendMapFragment);

		if (diaperListFragment.isAdded()) getChildFragmentManager().putFragment(outState, "diaperListFragment", diaperListFragment);

		if (profileFragment.isAdded()) getChildFragmentManager().putFragment(outState, "profileFragment", profileFragment);
	}

	@Override
	protected void onShown(){
		super.onShown();
		parentActive=true;
		LiquidGlassStyle style=GlobalUserPreferences.getActiveLiquidGlassStyle();
		if(style!=null && style!=LiquidGlassStyle.IOS) scheduleLiquidStartup();
		updateMapTabVisibility();
		showFeatureDialogIfNeeded();
		// 引导序列：位置权限 → 关闭后 2s → 开启实时通知
		// 同一版本只完整引导一次；用版本键控制升级用户也会重新触发
		showSetupGuideSequence();
		reloadNotificationsForUnreadCount();
	}

	/**
	 * 引导序列编排（版本相关）：
	 * 1. 若本版本引导已完成则跳过
	 * 2. 若未授权位置权限 → 立即展示位置权限 sheet，dismiss 后 postDelayed(2s) 触发实时通知引导
	 * 3. 若已授权 → 2s 后直接进入实时通知引导
	 */
	private void showSetupGuideSequence(){
		if(getActivity()==null) return;
		String version=BuildConfig.VERSION_NAME;
		String setupDoneKey="setupGuideDone_"+version;
		if(GlobalUserPreferences.getPrefs().getBoolean(setupDoneKey, false)) return;
		boolean hasLocation=LocationUtils.hasLocationPermission(getActivity());
		if(!hasLocation){
			// 立即展示位置权限 sheet，dismiss 后 2s 触发实时通知
			try{
				new LocationPermissionSheet(getActivity(), getActivity(), ()->{
					if(getActivity()==null || getActivity().isFinishing()) return;
					getActivity().getWindow().getDecorView().postDelayed(()->{
						showAutoStartGuideIfNeeded();
						markSetupGuideDoneIfPossible(version, setupDoneKey);
					}, 2000);
				}).show();
				return;
			}catch(Exception ignored){}
		}
		// 已授权或位置 sheet 弹出失败 → 2s 后弹实时通知引导
		getActivity().getWindow().getDecorView().postDelayed(()->{
			showAutoStartGuideIfNeeded();
			markSetupGuideDoneIfPossible(version, setupDoneKey);
		}, 2000);
	}

	/**
	 * 当 autoStart guide 不需要展示（OTHER 厂商或已展示过）时，标记本版本引导完成
	 */
	private void markSetupGuideDoneIfPossible(String version, String setupDoneKey){
		org.joinmastodon.android.ui.utils.OemUtils.Vendor vendor=org.joinmastodon.android.ui.utils.OemUtils.detectVendor();
		boolean autoStartShown=GlobalUserPreferences.getPrefs().getBoolean("autoStartGuideShown_"+version, false);
		// OTHER vendor 永远不会展示 autoStart guide → 直接标记完成
		// 非 OTHER 且尚未展示：等真正 dismiss 后再标记（见 showAutoStartGuideIfNeeded 内部逻辑）
		if(vendor==org.joinmastodon.android.ui.utils.OemUtils.Vendor.OTHER || autoStartShown){
			GlobalUserPreferences.getPrefs().edit().putBoolean(setupDoneKey, true).apply();
		}
	}

	private void showFeatureDialogIfNeeded(){
		if(featureDialog!=null || getActivity()==null)
			return;
		String version=BuildConfig.VERSION_NAME.split("-", 2)[0];
		if(!DIAPER_FEATURE_VERSION.equals(version)
				|| GlobalUserPreferences.getPrefs().getBoolean(FEATURE_DIALOG_SEEN_KEY, false))
			return;

		featureDialog=new M3AlertDialogBuilder(getActivity())
				.setTitle(getString(R.string.general_new_features_title))
				.setMessage(getString(R.string.general_new_features_body))
				.setPositiveButton(getString(R.string.compose_crisis_close), (dialog, which)->
						GlobalUserPreferences.getPrefs().edit().putBoolean(FEATURE_DIALOG_SEEN_KEY, true).apply())
				.setCancelable(false)
				.create();
		featureDialog.setOnDismissListener(dialog->featureDialog=null);
		featureDialog.show();
	}

	private void showAutoStartGuideIfNeeded(){
		if(autoStartGuideDialog!=null || getActivity()==null)
			return;
		org.joinmastodon.android.ui.utils.OemUtils.Vendor vendor=org.joinmastodon.android.ui.utils.OemUtils.detectVendor();
		if(vendor==org.joinmastodon.android.ui.utils.OemUtils.Vendor.OTHER)
			return;
		if(org.joinmastodon.android.ui.utils.OemUtils.isAutoStartGranted())
			return;
		if(GlobalUserPreferences.getPrefs().getBoolean("autoStartGuideShown_"+BuildConfig.VERSION_NAME, false))
			return;
		autoStartGuideDialog=new M3AlertDialogBuilder(getActivity())
				.setTitle(getString(R.string.general_realtime_notifications))
				.setMessage(getString(R.string.general_background_vendor, vendor.displayName))
				.setPositiveButton(getString(R.string.general_set_up), (dialog, which)->{
					GlobalUserPreferences.getPrefs().edit().putBoolean("autoStartGuideShown_"+BuildConfig.VERSION_NAME, true).apply();
					startActivity(new Intent(getActivity(), org.joinmastodon.android.ui.NotificationGuideActivity.class));
				})
				.setNegativeButton(getString(R.string.general_later), (dialog, which)->
						GlobalUserPreferences.getPrefs().edit().putBoolean("autoStartGuideShown_"+BuildConfig.VERSION_NAME, true).apply())
				.setCancelable(false)
				.create();
		autoStartGuideDialog.setOnDismissListener(dialog->{
			autoStartGuideDialog=null;
			// 引导序列完成标记（autoStart guide 已 dismiss）
			GlobalUserPreferences.getPrefs().edit()
					.putBoolean("setupGuideDone_"+BuildConfig.VERSION_NAME, true)
					.apply();
		});
		autoStartGuideDialog.show();
	}

	private void reloadNotificationsForUnreadCount(){
		Instance instance=AccountSessionManager.get(accountID).getInstanceInfo();
		if(instance==null)
			return;
		if(instance.getApiVersion()>=2){
			new GetUnreadNotificationsCount(EnumSet.allOf(NotificationType.class), NotificationType.getGroupableTypes())
					.setCallback(new Callback<>(){
						@Override
						public void onSuccess(GetUnreadNotificationsCount.Response result){
							updateUnreadNotificationsBadge(result.count, false);
						}

						@Override
						public void onError(ErrorResponse error){

						}
					})
					.exec(accountID);
		}else{
			List<Notification>[] notifications=new List[]{null};
			String[] marker={null};
			AccountSessionManager.get(accountID).reloadNotificationsMarker(m->{
				marker[0]=m;
				if(notifications[0]!=null){
					updateUnreadCountV1(notifications[0], marker[0]);
				}
			});

			new GetNotificationsV1(null, 40, EnumSet.allOf(NotificationType.class))
					.setCallback(new Callback<>(){
						@Override
						public void onSuccess(List<Notification> result){
							notifications[0]=result;
							if(marker[0]!=null)
								updateUnreadCountV1(notifications[0], marker[0]);
						}

						@Override
						public void onError(ErrorResponse error){}
					}).exec(accountID);
		}
	}

	@SuppressLint("DefaultLocale")
	private void updateUnreadCountV1(List<Notification> notifications, String marker){
		if(notifications.isEmpty() || ObjectIdComparator.INSTANCE.compare(notifications.get(0).id, marker)<=0){
			updateUnreadNotificationsBadge(0, false);
		}else{
			if(ObjectIdComparator.INSTANCE.compare(notifications.get(notifications.size()-1).id, marker)>0){
				updateUnreadNotificationsBadge(notifications.size(), true);
			}else{
				int count=0;
				for(Notification n:notifications){
					if(n.id.equals(marker))
						break;
					count++;
				}
				updateUnreadNotificationsBadge(count, false);
			}
		}
	}

	private void updateUnreadNotificationsBadge(int count, boolean more){
		unreadNotificationsBadgeText=count==0 ? null : String.format(more ? "%d+" : "%d", count);
		if(liquidNavigationController!=null){
			liquidNavigationController.setUnreadBadge(unreadNotificationsBadgeText);
		}else if(notificationsBadge!=null){
			if(count==0){
				notificationsBadge.setVisibility(View.GONE);
			}else{
				notificationsBadge.setVisibility(View.VISIBLE);
				notificationsBadge.setText(unreadNotificationsBadgeText);
			}
		}
		if(profileFragment!=null)
			profileFragment.setUnreadNotificationsBadge(unreadNotificationsBadgeText);
	}

	@Subscribe
	public void onNotificationsMarkerUpdated(NotificationsMarkerUpdatedEvent ev){
		if(!ev.accountID.equals(accountID))
			return;
		if(ev.clearUnread)
			updateUnreadNotificationsBadge(0, false);
	}

	@Subscribe
	public void onStatusDisplaySettingsChanged(StatusDisplaySettingsChangedEvent ev){
		// Glass settings are global even when Display was opened for a different account.
		if(navigationHost!=null && getActivity()!=null){
			if(!GlobalUserPreferences.isIosLiquidNavigationEnabled()){
				if(liquidNavigationController!=null || liquidStartupRunnable!=null) restoreClassicNavigation();
			}else if(liquidNavigationController==null || liquidStyle!=GlobalUserPreferences.getActiveLiquidGlassStyle()){
				scheduleLiquidStartup();
			}
		}

		// FIXME: figure this out
//		if(homeTabFragment.loaded)
//			homeTabFragment.rebuildAllDisplayItems();
	}

	private void cancelLiquidStartup(){
		if(content!=null && liquidStartupRunnable!=null)
			content.removeCallbacks(liquidStartupRunnable);
		liquidStartupRunnable=null;
	}

	private boolean usesHardwareGlass(){
		return liquidStyle==LiquidGlassStyle.HYPEROS || liquidStyle==LiquidGlassStyle.COLOROS;
	}

	private void stopLiquidCapture(){
		liquidCaptureStarted=false;
		if(glassAccessObserver!=null){ glassAccessObserver.cancel(); glassAccessObserver=null; }
		if(glassNbwObserver!=null){ glassNbwObserver.cancel(); glassNbwObserver=null; }
		if(fragmentContainer!=null){
			fragmentContainer.setHardwareBackdrop(null);
			fragmentContainer.setCaptureListener(null);
			fragmentContainer.setCaptureHeights(0, 0);
		}
		hardwareBackdrop=null;
		if(liquidToolbarController!=null) liquidToolbarController.setHardwareBackdrop(null);
		if(liquidNavigationController!=null) liquidNavigationController.setHardwareBackdrop(null);
	}

	private void resetHardwareGlass(){
		if(hardwareBackdrop!=null) hardwareBackdrop.clear();
	}

	private void updateHardwareGlassSource(){
		if(fragmentContainer!=null && usesHardwareGlass())
			fragmentContainer.setHardwareBackdrop(parentActive && currentTab!=R.id.tab_map ? hardwareBackdrop : null);
	}

	private void startHardwareGlass(BackdropCaptureFrameLayout owner){
		if(!parentActive || hardwareBackdrop!=null) return;
		AccountSession session=AccountSessionManager.getInstance().tryGetAccount(accountID);
		if(session==null) return;
		var token=session.token;
		String credential=token==null ? null : token.accessToken;
		ContentAccessCoordinator access=ContentAccessCoordinator.applies(session) ? session.getContentAccessCoordinator() : null;
		var nbw=session.getNBWForumOptionsRepository();
		LiquidGlassStyle recordingStyle=liquidStyle;
		int underlay=recordingStyle==LiquidGlassStyle.COLOROS ? colorOsGlassUnderlay(UiUtils.isDarkTheme()) : hyperOsGlassUnderlay(UiUtils.isDarkTheme());
		NativeGlassBackdrop backdrop=new NativeGlassBackdrop(owner, underlay,
				()->parentActive && currentTab!=R.id.tab_map && fragmentContainer==owner && liquidStyle==recordingStyle
						&& GlobalUserPreferences.getActiveLiquidGlassStyle()==recordingStyle && !AppSecurity.isLocked()
						&& AccountSessionManager.getInstance().getLastActiveAccount()==session && session.activated
						&& session.token==token && token!=null && java.util.Objects.equals(credential,token.accessToken)
						&& (access==null || !access.getSnapshot().withholdsContent())
						&& getActivity()!=null && (getActivity().getWindow().getAttributes().flags
								& android.view.WindowManager.LayoutParams.FLAG_SECURE)==0);
		hardwareBackdrop=backdrop;
		liquidNavigationController.setHardwareBackdrop(backdrop);
		if(liquidToolbarController!=null) liquidToolbarController.setHardwareBackdrop(backdrop);
		// Retire the display list as soon as a policy changes, before recording a fresh one.
		if(access!=null) glassAccessObserver=access.observe(snapshot->backdrop.clear());
		var confirmed=nbw.getSnapshot();
		glassNbwObserver=nbw.observe(new java.util.function.Consumer<NBWForumOptionsRepository.Snapshot>(){
			private long generation=confirmed.generation;
			private boolean displayed=confirmed.canDisplayRemote;
			@Override public void accept(NBWForumOptionsRepository.Snapshot value){
				if(value.generation==generation && value.canDisplayRemote==displayed) return;
				boolean retire=displayed && !value.canDisplayRemote;
				generation=value.generation;
				displayed=value.canDisplayRemote;
				backdrop.clear();
				if(retire && liquidToolbarController!=null) liquidToolbarController.closeMenu();
			}
		});
		updateHardwareGlassSource();
	}

	private void disposeLiquidNavigation(){
		clearNavigationMapSource();
		HomeLiquidNavigationController controller=liquidNavigationController;
		liquidNavigationController=null;
		if(controller!=null)
			controller.dispose();
	}

	private void disposeLiquidToolbar(){
		HomeLiquidToolbarController controller=liquidToolbarController;
		liquidToolbarController=null;
		liquidToolbarMenuOpen=false;
		if(controller!=null)
			controller.dispose();
	}

	private void restoreClassicNavigation(){
		cancelLiquidStartup();
		stopLiquidCapture();
		liquidHardwareVerified=false;
		if(content==null || navigationHost==null || toolbarHost==null || getActivity()==null)
			return;
		createNavigationBar(LayoutInflater.from(getActivity()));
		createLiquidToolbar();
	}

	private void scheduleLiquidStartup(){
		cancelLiquidStartup();
		if(content==null || fragmentContainer==null || !content.isAttachedToWindow()
				|| !GlobalUserPreferences.isIosLiquidNavigationEnabled())
			return;
		FragmentRootLinearLayout ownedContent=content;
		BackdropCaptureFrameLayout ownedContainer=fragmentContainer;
		liquidStartupRunnable=new Runnable(){
			@Override
			public void run(){
				if(liquidStartupRunnable!=this)
					return;
				liquidStartupRunnable=null;
				if(content!=ownedContent || fragmentContainer!=ownedContainer || getActivity()==null
						|| !ownedContent.isAttachedToWindow() || !ownedContainer.isAttachedToWindow())
					return;
				if(!GlobalUserPreferences.isIosLiquidNavigationEnabled()){
					restoreClassicNavigation();
					return;
				}
				// isHardwareAccelerated is meaningful only after attachment; check the actual view.
				if(!ownedContainer.isHardwareAccelerated()){
					restoreClassicNavigation();
					return;
				}
				liquidHardwareVerified=true;
				LiquidGlassStyle wantStyle=GlobalUserPreferences.getActiveLiquidGlassStyle();
				boolean styleChanged=liquidStyle!=wantStyle;
				liquidStyle=wantStyle;
				if(liquidNavigationController==null || styleChanged)
					createNavigationBar(LayoutInflater.from(getActivity()));
				if(!GlobalUserPreferences.isIosLiquidNavigationEnabled() || liquidNavigationController==null)
					return;
				if((liquidToolbarController==null || styleChanged) && homeTabFragment!=null)
					createLiquidToolbar();
				if(usesHardwareGlass()){
					startHardwareGlass(ownedContainer);
					updateMapTabVisibility();
					return;
				}
				if(!GlobalUserPreferences.isIosLiquidNavigationEnabled() || liquidCaptureStarted)
					return;
				HomeLiquidNavigationController ownedNavigation=liquidNavigationController;
				HomeLiquidToolbarController ownedToolbar=liquidToolbarController;
				ownedContainer.setCaptureListener((top, bottom)->{
					if(content!=ownedContent || fragmentContainer!=ownedContainer || !ownedContainer.isAttachedToWindow()
							|| liquidNavigationController!=ownedNavigation || liquidToolbarController!=ownedToolbar
							|| !GlobalUserPreferences.isIosLiquidNavigationEnabled())
						return;
					if(ownedToolbar!=null)
						ownedToolbar.setBackdropBitmap(currentTab==R.id.tab_home ? top : null);
					ownedNavigation.setBackdropBitmap(bottom);
				});
				liquidCaptureStarted=true;
				updateCaptureHeights();
				updateMapTabVisibility();
			}
		};
		ownedContent.post(liquidStartupRunnable);
	}

	private void createNavigationBar(LayoutInflater inflater){
		cancelLiquidStartup();
		stopLiquidCapture();
		disposeLiquidNavigation();
		navigationHost.removeAllViews();
		tabBar=null;
		tabBarWrap=null;
		tabBarAvatar=null;
		notificationsBadge=null;
		diaperNewFeatureBadge=null;

		Account self=AccountSessionManager.getInstance().getAccount(accountID).self;
		if(GlobalUserPreferences.isIosLiquidNavigationEnabled() && liquidHardwareVerified){
			liquidNavigationController=new HomeLiquidNavigationController(getActivity(), currentTab, self.avatar, this::onTabSelected, this::onTabLongClick, liquidStyle);
			navigationHost.addView(liquidNavigationController.getView(), new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
		}
		if(liquidNavigationController==null){
			fragmentContainer.setCaptureListener(null);
			inflater.inflate(R.layout.tab_bar, navigationHost, true);
			tabBar=navigationHost.findViewById(R.id.tabbar);
			tabBar.setListeners(this::onTabSelected, this::onTabLongClick);
			tabBarWrap=navigationHost.findViewById(R.id.tabbar_wrap);
			tabBarAvatar=tabBar.findViewById(R.id.tab_profile_ava);
			tabBarAvatar.setOutlineProvider(OutlineProviders.OVAL);
			tabBarAvatar.setClipToOutline(true);
			ViewImageLoader.loadWithoutAnimation(tabBarAvatar, null, new UrlImageLoaderRequest(self.avatar, V.dp(24), V.dp(24)));
			notificationsBadge=tabBar.findViewById(R.id.notifications_badge);
			diaperNewFeatureBadge=tabBar.findViewById(R.id.diaper_new_feature_badge);
		}
		selectTabInNavigation(currentTab);
		if(liquidNavigationController!=null)
			liquidNavigationController.setUnreadBadge(unreadNotificationsBadgeText);
		else if(notificationsBadge!=null){
			notificationsBadge.setVisibility(unreadNotificationsBadgeText==null ? View.GONE : View.VISIBLE);
			notificationsBadge.setText(unreadNotificationsBadgeText);
		}
		updateDiaperNewFeatureBadge();
		applyNavigationBottomInset();
		updateCaptureHeights();
		updateMapNavigationInsets();
	}

	private void createLiquidToolbar(){
		disposeLiquidToolbar();
		toolbarHost.removeAllViews();
		if(homeTabFragment==null)
			return;
		if(!GlobalUserPreferences.isIosLiquidNavigationEnabled() || !liquidHardwareVerified){
			homeTabFragment.setLiquidToolbarController(null);
			toolbarHost.setVisibility(View.GONE);
			updateCaptureHeights();
			return;
		}
		liquidToolbarController=new HomeLiquidToolbarController(
				getActivity(),
				homeTabFragment::onLiquidTimelineSelected,
				homeTabFragment::onLiquidNewPosts,
				homeTabFragment::onLiquidCompose,
				homeTabFragment::onLiquidMenuItem,
				liquidStyle
		);
		liquidToolbarController.setHardwareBackdrop(hardwareBackdrop);

		liquidToolbarController.setComposeMenu(composeMenuItems(getActivity()));

		liquidToolbarController.setMenuOpenListener(open->{
			liquidToolbarMenuOpen=open;
			updateCaptureHeights();
		});
		liquidToolbarController.setBackStateListener(this::homeBackStateChanged);
		liquidToolbarController.setContentTouchTarget(fragmentContainer);
		toolbarHost.addView(liquidToolbarController.getView(), new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
		homeTabFragment.setLiquidToolbarController(liquidToolbarController);
		applyLiquidToolbarInsets();
		updateLiquidToolbarVisibility();
		updateCaptureHeights();
	}

	/** The actual liquid compose model, also usable by offline interaction regression tests. */
	public static List<HomeToolbarComposeMenuItem> composeMenuItems(Context context){
		List<HomeToolbarComposeMenuItem> composeItems=new ArrayList<>();
		composeItems.add(new HomeToolbarComposeMenuItem(R.id.compose_post, context.getString(R.string.compose_menu_post), getNotes(MiuixIcons.INSTANCE)));
		composeItems.add(new HomeToolbarComposeMenuItem(R.id.compose_friend_request, context.getString(R.string.compose_menu_friend_request), getContactsBook(MiuixIcons.INSTANCE)));
		composeItems.add(new HomeToolbarComposeMenuItem(R.id.compose_friend_card, context.getString(R.string.compose_menu_friend_card), getContactsBook(MiuixIcons.INSTANCE), R.drawable.ic_friend_card));
		composeItems.add(new HomeToolbarComposeMenuItem(R.id.compose_album, context.getString(R.string.baby_albums_compose_upload), getImage(MiuixIcons.INSTANCE)));
		composeItems.add(new HomeToolbarComposeMenuItem(R.id.compose_novel, context.getString(R.string.compose_menu_novel), getNotes(MiuixIcons.INSTANCE), R.drawable.ic_novel_rebuilt));
		return composeItems;
	}

	private void applyLiquidToolbarInsets(){
		if(liquidToolbarController!=null)
			liquidToolbarController.setStatusBarInset(topSystemInset);
		updateCaptureHeights();
	}

	private void updateLiquidToolbarVisibility(){
		boolean homeVisible=GlobalUserPreferences.isIosLiquidNavigationEnabled() && liquidToolbarController!=null && currentTab==R.id.tab_home;
		if(toolbarHost!=null)
			toolbarHost.setVisibility(homeVisible ? View.VISIBLE : View.GONE);
		if(liquidToolbarController!=null)
			liquidToolbarController.getView().setVisibility(homeVisible ? View.VISIBLE : View.GONE);
		if(!homeVisible && liquidToolbarController!=null)
			liquidToolbarController.closeMenu();
		updateCaptureHeights();
	}

	private void updateMapNavigationInsets(){
		if(friendMapFragment!=null)
			friendMapFragment.setNavigationInsets(topSystemInset, navigationHost==null ? 0 : navigationHost.getHeight());
	}

	private void updateMapTabVisibility(){
		if(friendMapFragment!=null){
			updateMapNavigationInsets();
			boolean mapVisible=parentActive && currentTab==R.id.tab_map && friendMapFragment.isAdded() && !friendMapFragment.isHidden();
			// Bind before activation: setTabVisible can synchronously enter LOADING, while
			// the provider View is only created later when access becomes READY.
			updateNavigationMapSource(mapVisible);
			friendMapFragment.setTabVisible(mapVisible);
		}else{
			clearNavigationMapSource();
		}
		homeBackStateChanged();
	}

	private void clearNavigationMapSource(){
		if(navigationBackdropFragment!=null)
			navigationBackdropFragment.setMapBackdropListener(null);
		navigationBackdropFragment=null;
		navigationBackdropController=null;
		if(liquidNavigationController!=null)
			liquidNavigationController.setMapBackdropActive(false,-1f);
	}

	private void updateNavigationMapSource(boolean mapVisible){
		if(!mapVisible || liquidNavigationController==null){
			clearNavigationMapSource();
			return;
		}
		HomeLiquidNavigationController ownedNavigation=liquidNavigationController;
		FriendMapFragment ownedMap=friendMapFragment;
		ownedNavigation.setMapBackdropActive(true,MapGlassPolicy.liquidSurfaceAlpha(UiUtils.isDarkTheme(),true));
		if(navigationBackdropFragment==ownedMap && navigationBackdropController==ownedNavigation)
			return;
		if(navigationBackdropFragment!=null)
			navigationBackdropFragment.setMapBackdropListener(null);
		navigationBackdropFragment=ownedMap;
		navigationBackdropController=ownedNavigation;
		ownedMap.setMapBackdropListener((source,snapshot)->{
			if(liquidNavigationController!=ownedNavigation || navigationBackdropController!=ownedNavigation
					|| navigationBackdropFragment!=ownedMap || friendMapFragment!=ownedMap
					|| !parentActive || currentTab!=R.id.tab_map || content==null)
				return;
			ownedNavigation.setMapBackdrop(source==null ? null : ownedMap.getMapGlassFrames());
		});
	}

	private void updateCaptureHeights(){
		if(fragmentContainer==null)
			return;
		boolean liquid=GlobalUserPreferences.isIosLiquidNavigationEnabled() && liquidNavigationController!=null;
		int topHeight=0;
		if(liquidStyle==LiquidGlassStyle.IOS && liquid && liquidCaptureStarted && toolbarHost!=null && toolbarHost.getVisibility()==View.VISIBLE && currentTab==R.id.tab_home && liquidToolbarController!=null)
			topHeight=topSystemInset+V.dp(homeToolbarCaptureHeightDp(liquidToolbarMenuOpen));
		int bottomHeight=navigationHost==null ? 0 : navigationHost.getHeight();
		fragmentContainer.setCaptureHeights(topHeight, liquidStyle==LiquidGlassStyle.IOS && liquid && liquidCaptureStarted ? bottomHeight : 0);
		if(homeTabFragment!=null)
			homeTabFragment.setLiquidNavBottomInset(liquid ? bottomHeight : 0);
	}

	private final Runnable mapBackAction=()->{ if(friendMapFragment!=null) friendMapFragment.onBackPressed(); };
	private final Runnable liquidBackAction=()->{ if(liquidToolbarController!=null) liquidToolbarController.onBackPressed(); };

	public Runnable getHomeBackAction(){
		if(!parentActive) return null;
		if(currentTab==R.id.tab_map && friendMapFragment!=null && friendMapFragment.hasBackAction()) return mapBackAction;
		if(currentTab==R.id.tab_home && liquidToolbarController!=null && liquidToolbarController.hasBackAction()) return liquidBackAction;
		return null;
	}

	/** Never capture a hidden map/payment/tab surface for predictive Back. */
	public boolean canPreviewBackDestination(){ return startupTimeline()!=null; }

	private void homeBackStateChanged(){
		if(getActivity() instanceof org.joinmastodon.android.ui.navigation.StackBackActivity host) host.refreshBackCallbacks();
	}

	public boolean onBackPressed(){
		if(parentActive && currentTab==R.id.tab_map && friendMapFragment!=null && friendMapFragment.onBackPressed())
			return true;
		return liquidToolbarController!=null && liquidToolbarController.onBackPressed();
	}

	private void selectTabInNavigation(@IdRes int tab){
		tab=normalizeTab(tab);
		if(liquidNavigationController!=null)
			liquidNavigationController.setSelectedTab(tab);
		else if(tabBar!=null)
			tabBar.selectTab(tab);
	}

	private void applyNavigationBottomInset(){
		if(liquidNavigationController!=null)
			liquidNavigationController.setBottomInset(bottomSystemInset);
		else if(tabBarWrap!=null)
			tabBarWrap.setPadding(0, 0, 0, bottomSystemInset>0 ? Math.max(bottomSystemInset, V.dp(24)) : 0);
		int navOverlay=GlobalUserPreferences.isIosLiquidNavigationEnabled() && liquidNavigationController!=null ? 0 : V.dp(56)+(bottomSystemInset>0 ? bottomSystemInset : 0);
		if(homeTabFragment!=null)
			homeTabFragment.setFabBottomInset(navOverlay);
		if(conversationsFragment!=null)
			conversationsFragment.setTabBarBottomInset(navOverlay);
	}

	@Override
	public String getAccountID() {
		return accountID;
	}

	@Override
	public void onProvideAssistContent(AssistContent content){
		if(fragmentForTab(currentTab) instanceof AssistContentProviderFragment provider){
			provider.onProvideAssistContent(content);
		}
	}
}
