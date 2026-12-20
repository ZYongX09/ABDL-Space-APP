package org.joinmastodon.android.fragments.settings;

import android.app.Fragment;

import org.joinmastodon.android.fragments.sponsors.SponsorCenterFragment;

/** Exact navigation edges that may reveal a settings parent in the same fragment stack. */
public final class SettingsBackPreview{
	private SettingsBackPreview(){}

	public static boolean allows(Fragment current,Fragment previous){
		Class<?> from=current.getClass(), to=previous.getClass();
		if(to==SettingsMainFragment.class){
			return from==SettingsAccountFragment.class || from==SettingsDisplayFragment.class || from==SettingsBehaviorFragment.class
					|| from==OpenSourceLicensesFragment.class;
		}
		if(to==SettingsAccountFragment.class){
			return from==SettingsPrivacyFragment.class || from==SettingsNotificationsFragment.class
					|| from==SettingsPostingDefaultsFragment.class || from==SettingsTranslationFragment.class
					|| from==SettingsFiltersFragment.class || from==SettingsServerFragment.class || from==SponsorCenterFragment.class;
		}
		if(to==SettingsFiltersFragment.class) return from==EditFilterFragment.class;
		if(to==EditFilterFragment.class) return from==FilterWordsFragment.class || from==FilterContextFragment.class;
		return false;
	}
}
