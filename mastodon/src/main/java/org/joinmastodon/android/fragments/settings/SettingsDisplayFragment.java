package org.joinmastodon.android.fragments.settings;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.view.WindowManager;
import android.widget.ImageView;

import org.joinmastodon.android.E;
import org.joinmastodon.android.GlobalUserPreferences;
import org.joinmastodon.android.GlobalUserPreferences.LiquidGlassStyle;
import org.joinmastodon.android.MastodonApp;
import org.joinmastodon.android.R;
import org.joinmastodon.android.api.session.AccountLocalPreferences;
import org.joinmastodon.android.api.session.AccountSession;
import org.joinmastodon.android.api.session.AccountSessionManager;
import org.joinmastodon.android.events.StatusDisplaySettingsChangedEvent;
import org.joinmastodon.android.model.viewmodel.CheckableListItem;
import org.joinmastodon.android.model.viewmodel.ListItem;
import org.joinmastodon.android.ui.M3AlertDialogBuilder;
import org.joinmastodon.android.ui.navigation.StackBackActivity;
import org.joinmastodon.android.ui.seamless.SharedViewRom;
import org.joinmastodon.android.ui.adapters.GenericListItemsAdapter;
import org.joinmastodon.android.ui.viewholders.ListItemViewHolder;
import androidx.recyclerview.widget.RecyclerView;
import org.joinmastodon.android.ui.utils.LiquidGlassCompatibility;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import me.grishka.appkit.FragmentStackActivity;

public class SettingsDisplayFragment extends BaseSettingsFragment<Void>{
	private ImageView themeTransitionWindowView;
	private ListItem<Void> themeItem;
	private CheckableListItem<Void> showCWsItem, hideSensitiveMediaItem, interactionCountsItem, emojiInNamesItem, dynamicColorsItem;

	// MOSHIDON:
	private ListItem<Void> colorItem;
	private CheckableListItem<Void> trueBlackModeItem, iosLiquidNavigationItem, seamlessTransitionsItem, predictiveBackItem;
	private ListItem<Void> liquidGlassStyleItem;
	private AccountLocalPreferences lp;
	private AlertDialog liquidNavigationDialog, liquidGlassStyleDialog;

	@Override
	public void onCreate(Bundle savedInstanceState){
		super.onCreate(savedInstanceState);
		setTitle(R.string.settings_display);

		// MOSHIDON:
		AccountSession s=AccountSessionManager.get(accountID);
		lp=s.getLocalPreferences();

		List<ListItem<Void>> items=new ArrayList<>();
		items.add(themeItem=new ListItem<>(R.string.settings_theme, getAppearanceValue(), R.drawable.ic_dark_mode_24px, this::onAppearanceClick));

		// MOSHIDON: we use out own theme variations
//		if(Build.VERSION.SDK_INT>=Build.VERSION_CODES.S){
//			items.add(dynamicColorsItem=new CheckableListItem<>(R.string.settings_use_dynamic_colors, 0, CheckableListItem.Style.SWITCH, GlobalUserPreferences.useDynamicColors, R.drawable.ic_palette_24px, item->{
//				toggleCheckableItem(item);
//				setUseDynamicColors(item.checked);
//			}));
//			dynamicColorsItem.checkedChangeListener=this::setUseDynamicColors;
//		}

		// MOSHIDON:
		items.add(colorItem=new ListItem<>(getString(R.string.sk_settings_color_palette), getColorPaletteValue(), R.drawable.ic_fluent_color_24_regular, this::onColorClick));
		items.add(trueBlackModeItem=new CheckableListItem<>(R.string.sk_settings_true_black, R.string.mo_setting_true_black_summary, CheckableListItem.Style.SWITCH, GlobalUserPreferences.trueBlackTheme, R.drawable.ic_fluent_dark_theme_24_regular, i->onTrueBlackModeClick(), true));
		if(GlobalUserPreferences.isIosLiquidNavigationSupported()){
			items.add(iosLiquidNavigationItem=new CheckableListItem<>(R.string.settings_ios_liquid_navigation,
					R.string.settings_ios_liquid_navigation_summary,
					CheckableListItem.Style.SWITCH, GlobalUserPreferences.useIosLiquidNavigation, R.drawable.ic_fluent_navigation_24_regular,
					item->requestLiquidNavigation(!item.checked)));
			iosLiquidNavigationItem.checkedChangeListener=this::requestLiquidNavigation;
			liquidGlassStyleItem=new ListItem<>(R.string.settings_liquid_glass_style,
					getLiquidGlassStyleLabel(GlobalUserPreferences.getLiquidGlassStyle()), R.drawable.ic_fluent_blur_24_regular,
					this::onLiquidGlassStyleClick);
			if(GlobalUserPreferences.isIosLiquidNavigationEnabled())
				items.add(liquidGlassStyleItem);
		}

		items.add(seamlessTransitionsItem=new CheckableListItem<>(R.string.settings_seamless_transitions,
				R.string.settings_seamless_transitions_summary, CheckableListItem.Style.SWITCH,
				false, R.drawable.ic_animation_24px, item->setSeamlessTransitions(!item.checked)));
		seamlessTransitionsItem.checkedChangeListener=this::setSeamlessTransitions;
		updateSeamlessTransitions(SharedViewRom.availability());
		if(GlobalUserPreferences.isPredictiveBackAnimationSupported()){
			items.add(predictiveBackItem=new CheckableListItem<>(R.string.settings_predictive_back,
					R.string.settings_predictive_back_summary, CheckableListItem.Style.SWITCH,
					GlobalUserPreferences.isPredictiveBackAnimationEnabled(), R.drawable.ic_animation_24px,
					item->setPredictiveBack(!item.checked)));
			predictiveBackItem.checkedChangeListener=this::setPredictiveBack;
		}
		items.add(showCWsItem=new CheckableListItem<>(R.string.settings_show_cws, 0, CheckableListItem.Style.SWITCH, GlobalUserPreferences.showCWs, R.drawable.ic_warning_24px, this::toggleCheckableItem));
		items.add(hideSensitiveMediaItem=new CheckableListItem<>(R.string.settings_hide_sensitive_media, 0, CheckableListItem.Style.SWITCH, GlobalUserPreferences.hideSensitiveMedia, R.drawable.ic_no_adult_content_24px, this::toggleCheckableItem));
		items.add(interactionCountsItem=new CheckableListItem<>(R.string.settings_show_interaction_counts, 0, CheckableListItem.Style.SWITCH, GlobalUserPreferences.showInteractionCounts, R.drawable.ic_social_leaderboard_24px, this::toggleCheckableItem));
		items.add(emojiInNamesItem=new CheckableListItem<>(R.string.settings_show_emoji_in_names, 0, CheckableListItem.Style.SWITCH, GlobalUserPreferences.customEmojiInNames, R.drawable.ic_emoticon_24px, this::toggleCheckableItem));
		onDataLoaded(items);
	}

	@Override
	protected RecyclerView.Adapter<?> getAdapter(){
		return itemsAdapter=new GenericListItemsAdapter<Void>(imgLoader, data){
			@Override
			public ListItemViewHolder<?> onCreateViewHolder(android.view.ViewGroup parent, int viewType){
				if(viewType!=R.id.list_item_switch) return super.onCreateViewHolder(parent, viewType);
				return new org.joinmastodon.android.ui.viewholders.SwitchListItemViewHolder(parent.getContext(), parent, false){
					@Override
					public void onBind(CheckableListItem<?> item){
						super.onBind(item);
						// The full system-level name must remain readable on narrow/large-text screens.
						// Do this on every rebind too, without changing other settings rows or hit areas.
						if(item.titleRes==R.string.settings_seamless_transitions || item.titleRes==R.string.settings_predictive_back)
							title.setMaxLines(Integer.MAX_VALUE);
					}
				};
			}
		};
	}

	@Override
	protected void doLoadData(int offset, int count){}

	@Override
	public void onAttach(Activity activity){
		super.onAttach(activity);
		if(themeTransitionWindowView!=null){
			// Activity has finished recreating. Remove the overlay.
			activity.getSystemService(WindowManager.class).removeView(themeTransitionWindowView);
			themeTransitionWindowView=null;
		}
	}

	@Override
	protected void onHidden(){
		super.onHidden();
		dismissLiquidNavigationDialog();
		dismissLiquidGlassStyleDialog();
		GlobalUserPreferences.showCWs=showCWsItem.checked;
		GlobalUserPreferences.hideSensitiveMedia=hideSensitiveMediaItem.checked;
		GlobalUserPreferences.showInteractionCounts=interactionCountsItem.checked;
		GlobalUserPreferences.customEmojiInNames=emojiInNamesItem.checked;
		GlobalUserPreferences.save();
		E.post(new StatusDisplaySettingsChangedEvent(accountID));
	}

	@Override
	protected void onShown(){
		super.onShown();
		if(seamlessTransitionsItem!=null) updateSeamlessTransitions(SharedViewRom.availability());
		updateLiquidNavigationItems();
	}

	@Override
	public void onResume(){
		super.onResume();
		// Recheck the live ROM flag after returning from system settings or the background.
		if(!isHidden() && seamlessTransitionsItem!=null) updateSeamlessTransitions(SharedViewRom.availability());
	}

	private void updateSeamlessTransitions(SharedViewRom.Availability availability){
		boolean supported=availability==SharedViewRom.Availability.SUPPORTED;
		seamlessTransitionsItem.isEnabled=supported;
		// An unavailable runtime must not look active or overwrite the user's stored choice.
		seamlessTransitionsItem.checked=supported && GlobalUserPreferences.useSeamlessTransitions;
		seamlessTransitionsItem.subtitleRes=switch(availability){
			case SUPPORTED -> R.string.settings_seamless_transitions_summary;
			case UNSUPPORTED -> R.string.settings_seamless_transitions_unsupported;
			case INTERFACE_INCOMPATIBLE -> R.string.settings_seamless_transitions_incompatible;
			case DISABLED -> R.string.settings_seamless_transitions_disabled;
			case QUERY_FAILED -> R.string.settings_seamless_transitions_query_failed;
		};
		rebindItem(seamlessTransitionsItem);
	}

	private void setSeamlessTransitions(boolean enabled){
		if(seamlessTransitionsItem==null) return;
		boolean wasEnabled=seamlessTransitionsItem.isEnabled;
		SharedViewRom.Availability availability=SharedViewRom.availability();
		if(!wasEnabled || availability!=SharedViewRom.Availability.SUPPORTED){
			// Rebind also rolls back a CompoundButton toggle or a stale/programmatic callback.
			updateSeamlessTransitions(availability);
			return;
		}
		GlobalUserPreferences.setSeamlessTransitionsEnabled(enabled);
		updateSeamlessTransitions(availability);
	}

	private void setPredictiveBack(boolean enabled){
		if(predictiveBackItem==null) return;
		GlobalUserPreferences.setPredictiveBackAnimationEnabled(enabled);
		predictiveBackItem.checked=GlobalUserPreferences.isPredictiveBackAnimationEnabled();
		if(getActivity() instanceof StackBackActivity host) host.onPredictiveBackPreferenceChanged();
		// Also bind the next holder if RecyclerView is between layouts when the row is tapped.
		int position=data.indexOf(predictiveBackItem);
		if(position>=0 && itemsAdapter!=null) itemsAdapter.notifyItemChanged(position);
		rebindItem(predictiveBackItem);
	}

	private void requestLiquidNavigation(boolean enabled){
		if(iosLiquidNavigationItem==null || !GlobalUserPreferences.isIosLiquidNavigationSupported())
			return;
		iosLiquidNavigationItem.checked=GlobalUserPreferences.useIosLiquidNavigation;
		rebindItem(iosLiquidNavigationItem);
		if(liquidNavigationDialog!=null || iosLiquidNavigationItem.checked==enabled)
			return;
		if(enabled && LiquidGlassCompatibility.shouldWarnAboutPerformance()){
			liquidNavigationDialog=new M3AlertDialogBuilder(getActivity())
					.setTitle(R.string.settings_liquid_glass_performance_title)
					.setMessage(R.string.settings_liquid_glass_performance_message)
					.setNegativeButton(R.string.cancel, null)
					.setPositiveButton(R.string.settings_liquid_glass_enable_anyway, (dialog, which)->{
						if(liquidNavigationDialog!=dialog || !isAdded() || isHidden())
							return;
						liquidNavigationDialog=null;
						setLiquidNavigation(true);
					})
					.create();
			AlertDialog dialog=liquidNavigationDialog;
			dialog.setOnDismissListener(ignored->{
				if(liquidNavigationDialog==dialog)
					liquidNavigationDialog=null;
			});
			dialog.show();
		}else{
			setLiquidNavigation(enabled);
		}
	}

	private void setLiquidNavigation(boolean enabled){
		if(!GlobalUserPreferences.isIosLiquidNavigationSupported() || GlobalUserPreferences.useIosLiquidNavigation==enabled)
			return;
		GlobalUserPreferences.useIosLiquidNavigation=enabled;
		GlobalUserPreferences.save();
		updateLiquidNavigationItems();
		E.post(new StatusDisplaySettingsChangedEvent(accountID));
	}

	private void updateLiquidNavigationItems(){
		if(iosLiquidNavigationItem==null)
			return;
		boolean checked=GlobalUserPreferences.useIosLiquidNavigation;
		if(iosLiquidNavigationItem.checked!=checked){
			iosLiquidNavigationItem.checked=checked;
			rebindItem(iosLiquidNavigationItem);
		}

		int stylePosition=data.indexOf(liquidGlassStyleItem);
		if(GlobalUserPreferences.isIosLiquidNavigationEnabled()){
			int label=getLiquidGlassStyleLabel(GlobalUserPreferences.getLiquidGlassStyle());
			if(stylePosition==-1){
				liquidGlassStyleItem.subtitleRes=label;
				stylePosition=data.indexOf(iosLiquidNavigationItem)+1;
				data.add(stylePosition, liquidGlassStyleItem);
				if(itemsAdapter!=null) itemsAdapter.notifyItemInserted(stylePosition);
			}else if(liquidGlassStyleItem.subtitleRes!=label){
				liquidGlassStyleItem.subtitleRes=label;
				if(itemsAdapter!=null) itemsAdapter.notifyItemChanged(stylePosition, liquidGlassStyleItem);
			}
		}else if(stylePosition!=-1){
			dismissLiquidGlassStyleDialog();
			data.remove(stylePosition);
			if(itemsAdapter!=null) itemsAdapter.notifyItemRemoved(stylePosition);
		}
	}

	private static int getLiquidGlassStyleLabel(LiquidGlassStyle style){
		return switch(style){
			case IOS -> R.string.settings_liquid_glass_style_ios;
			case HYPEROS -> R.string.settings_liquid_glass_style_hyperos;
			case COLOROS -> R.string.settings_liquid_glass_style_coloros;
		};
	}

	private void onLiquidGlassStyleClick(ListItem<?> item){
		if(liquidGlassStyleDialog!=null || !isResumed() || isHidden() || !GlobalUserPreferences.isIosLiquidNavigationEnabled())
			return;
		LiquidGlassStyle[] styles=LiquidGlassStyle.values();
		CharSequence[] labels=new CharSequence[styles.length];
		for(int i=0;i<styles.length;i++)
			labels[i]=getText(getLiquidGlassStyleLabel(styles[i]));
		int selected=Arrays.asList(styles).indexOf(GlobalUserPreferences.getLiquidGlassStyle());
		AlertDialog dialog=new M3AlertDialogBuilder(getActivity())
				.setTitle(R.string.settings_liquid_glass_style)
				.setSingleChoiceItems(labels, selected, (dlg, which)->{
					if(liquidGlassStyleDialog!=dlg || !liquidGlassStyleDialog.isShowing())
						return;
					dismissLiquidGlassStyleDialog();
					if(!isResumed() || isHidden() || !GlobalUserPreferences.isIosLiquidNavigationEnabled()
							|| !GlobalUserPreferences.setLiquidGlassStyle(styles[which]))
						return;
					updateLiquidNavigationItems();
					E.post(new StatusDisplaySettingsChangedEvent(accountID));
				})
				.setNegativeButton(R.string.cancel, null)
				.create();
		liquidGlassStyleDialog=dialog;
		dialog.setOnDismissListener(ignored->{
			if(liquidGlassStyleDialog==dialog)
				liquidGlassStyleDialog=null;
		});
		dialog.show();
	}

	private void dismissLiquidGlassStyleDialog(){
		AlertDialog dialog=liquidGlassStyleDialog;
		liquidGlassStyleDialog=null;
		if(dialog!=null)
			dialog.dismiss();
	}

	private void dismissLiquidNavigationDialog(){
		AlertDialog dialog=liquidNavigationDialog;
		liquidNavigationDialog=null;
		if(dialog!=null)
			dialog.dismiss();
	}

	@Override
	public void onPause(){
		dismissLiquidNavigationDialog();
		dismissLiquidGlassStyleDialog();
		super.onPause();
	}

	private int getAppearanceValue(){
		return switch(GlobalUserPreferences.theme){
			case AUTO -> R.string.theme_auto;
			case LIGHT -> R.string.theme_light;
			case DARK -> R.string.theme_dark;
		};
	}

	private void onAppearanceClick(ListItem<?> item_){
		int selected=switch(GlobalUserPreferences.theme){
			case LIGHT -> 0;
			case DARK -> 1;
			case AUTO -> 2;
		};
		new M3AlertDialogBuilder(getActivity())
				.setTitle(R.string.settings_theme)
				.setSingleChoiceItems((String[])IntStream.of(R.string.theme_light, R.string.theme_dark, R.string.theme_auto).mapToObj(this::getString).toArray(String[]::new),
						selected, (dlg, item)->{
							GlobalUserPreferences.ThemePreference pref=switch(item){
								case 0 -> GlobalUserPreferences.ThemePreference.LIGHT;
								case 1 -> GlobalUserPreferences.ThemePreference.DARK;
								case 2 -> GlobalUserPreferences.ThemePreference.AUTO;
								default -> throw new IllegalStateException("Unexpected value: "+item);
							};
							if(pref!=GlobalUserPreferences.theme){
								GlobalUserPreferences.ThemePreference prev=GlobalUserPreferences.theme;
								GlobalUserPreferences.theme=pref;
								GlobalUserPreferences.save();
								themeItem.subtitleRes=getAppearanceValue();
								rebindItem(themeItem);
								maybeApplyNewThemeRightNow(prev);
							}
							dlg.dismiss();
						})
				.show();
	}

	// MOSHIDON:
	private void onColorClick(ListItem<?> item_){
		boolean multiple=AccountSessionManager.getInstance().getLoggedInAccounts().size() > 1;
		int selected=colorSelectionIndex(lp, multiple);
		int[] newSelected={selected};
		List<String> items=Arrays.stream(AccountLocalPreferences.ColorPreference.values()).map(AccountLocalPreferences.ColorPreference::getName).map(this::getString).collect(Collectors.toList());
		if(multiple)
			items.add(0, getString(R.string.sk_settings_color_palette_default, items.get(GlobalUserPreferences.color.ordinal())));

		Consumer<Boolean> save=(asDefault)->{
			AccountLocalPreferences.ColorPreference previous=lp.getCurrentColor();
			applyColorSelection(lp, multiple, newSelected[0], asDefault);
			colorItem.subtitle=getColorPaletteValue();
			rebindItem(colorItem);
			maybeApplyNewThemeRightNow(null, previous, null);
		};

		AlertDialog.Builder alert=new M3AlertDialogBuilder(getActivity())
				.setTitle(R.string.sk_settings_color_palette)
				.setSingleChoiceItems(items.stream().toArray(String[]::new),
						selected, (dlg, item)->newSelected[0]=item)
				.setPositiveButton(R.string.ok, (dlg, item)->save.accept(false))
				.setNegativeButton(R.string.cancel, null);
		if(multiple) alert.setNeutralButton(R.string.sk_set_as_default, (dlg, item)->save.accept(true));
		alert.show();
	}

	static int colorSelectionIndex(AccountLocalPreferences preferences, boolean multiple){
		return multiple && preferences.color==null ? 0 : preferences.getCurrentColor().ordinal()+(multiple ? 1 : 0);
	}

	static void applyColorSelection(AccountLocalPreferences preferences, boolean multiple, int selected, boolean asDefault){
		boolean inherits=multiple && selected==0;
		AccountLocalPreferences.ColorPreference chosen=inherits ? null : AccountLocalPreferences.ColorPreference.values()[selected-(multiple ? 1 : 0)];
		preferences.color=asDefault ? null : chosen;
		preferences.save();
		if((asDefault || !multiple) && chosen!=null){
			GlobalUserPreferences.color=chosen;
			GlobalUserPreferences.colorExplicitlyChosen=true;
			GlobalUserPreferences.save();
		}
	}

	private void setUseDynamicColors(boolean useDynamicColors){
		dynamicColorsItem.checked=useDynamicColors;
		GlobalUserPreferences.useDynamicColors=useDynamicColors;
		GlobalUserPreferences.save();
		restartActivityToApplyNewTheme();
	}

	// MOSHIDON:
	private String getColorPaletteValue(){
		AccountLocalPreferences.ColorPreference color=AccountSessionManager.get(accountID).getLocalPreferences().color;
		return color==null
				? getString(R.string.sk_settings_color_palette_default, getString(GlobalUserPreferences.color.getName()))
				: getString(color.getName());
	}

	// MOSHIDON: may the overlords forgive my overloads
	private void maybeApplyNewThemeRightNow(GlobalUserPreferences.ThemePreference prevTheme) {
		maybeApplyNewThemeRightNow(prevTheme,null, null);
	}

	// MOSHIDON:
	private void onTrueBlackModeClick(){
		toggleCheckableItem(trueBlackModeItem);
		boolean prev=GlobalUserPreferences.trueBlackTheme;
		GlobalUserPreferences.trueBlackTheme=trueBlackModeItem.checked;
		maybeApplyNewThemeRightNow(null, null, prev);
	}

	// MOSHIDON: more parameters because we need more things
	private void maybeApplyNewThemeRightNow(GlobalUserPreferences.ThemePreference prevTheme, AccountLocalPreferences.ColorPreference prevColor, Boolean prevTrueBlack){
		if(prevTheme==null) prevTheme=GlobalUserPreferences.theme;
		if(prevTrueBlack==null) prevTrueBlack=GlobalUserPreferences.trueBlackTheme;
		if(prevColor==null) prevColor=lp.getCurrentColor();

		boolean isCurrentDark=prevTheme==GlobalUserPreferences.ThemePreference.DARK ||
				(prevTheme==GlobalUserPreferences.ThemePreference.AUTO && Build.VERSION.SDK_INT>=30 && getResources().getConfiguration().isNightModeActive());
		boolean isNewDark=GlobalUserPreferences.theme==GlobalUserPreferences.ThemePreference.DARK ||
				(GlobalUserPreferences.theme==GlobalUserPreferences.ThemePreference.AUTO && Build.VERSION.SDK_INT>=30 && getResources().getConfiguration().isNightModeActive());

		// MOSHIDON
		boolean isNewBlack=GlobalUserPreferences.trueBlackTheme;
		if(isCurrentDark!=isNewDark || prevColor!=lp.getCurrentColor() || (isNewDark && prevTrueBlack!=isNewBlack)){
			restartActivityToApplyNewTheme();
		}
	}

	private void restartActivityToApplyNewTheme(){
		// Calling activity.recreate() causes a black screen for like half a second.
		// So, let's take a screenshot and overlay it on top to create the illusion of a smoother transition.
		// As a bonus, we can fade it out to make it even smoother.
		if(Build.VERSION.SDK_INT>=Build.VERSION_CODES.N && Build.VERSION.SDK_INT<Build.VERSION_CODES.S){
			View activityDecorView=getActivity().getWindow().getDecorView();
			Bitmap bitmap=Bitmap.createBitmap(activityDecorView.getWidth(), activityDecorView.getHeight(), Bitmap.Config.ARGB_8888);
			activityDecorView.draw(new Canvas(bitmap));
			themeTransitionWindowView=new ImageView(MastodonApp.context);
			themeTransitionWindowView.setImageBitmap(bitmap);
			WindowManager.LayoutParams lp=new WindowManager.LayoutParams(WindowManager.LayoutParams.TYPE_APPLICATION);
			lp.flags=WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE |
					WindowManager.LayoutParams.FLAG_LAYOUT_INSET_DECOR | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS;
			lp.systemUiVisibility=View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_STABLE;
			lp.systemUiVisibility|=(activityDecorView.getWindowSystemUiVisibility() & (View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR | View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR));
			lp.width=lp.height=WindowManager.LayoutParams.MATCH_PARENT;
			lp.token=getActivity().getWindow().getAttributes().token;
			lp.windowAnimations=R.style.window_fade_out;
			MastodonApp.context.getSystemService(WindowManager.class).addView(themeTransitionWindowView, lp);
		}
		getActivity().recreate();
	}

	@Override
	public void onViewCreated(View view, Bundle savedInstanceState){
		super.onViewCreated(view, savedInstanceState);
		((FragmentStackActivity)getActivity()).invalidateSystemBarColors(this);
	}
}
