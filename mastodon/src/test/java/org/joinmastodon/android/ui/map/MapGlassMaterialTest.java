package org.joinmastodon.android.ui.map;

import android.content.Context;
import android.view.View;

import org.joinmastodon.android.CompatibilityTestApplication;
import org.joinmastodon.android.ui.compose.navigation.MapNavigationBackdrop;
import org.joinmastodon.android.R;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import me.grishka.appkit.utils.V;

@RunWith(RobolectricTestRunner.class)
@Config(sdk={26,32,35}, application=CompatibilityTestApplication.class)
public class MapGlassMaterialTest{
	private Context context;
	@Before public void setup(){
		context=RuntimeEnvironment.getApplication(); context.setTheme(R.style.Theme_Mastodon_Dark);
		V.setApplicationContext(context);
	}

	@Test public void frameSourceCanArriveBeforeTheFirstSnapshot(){
		MapGlassMaterial material=new MapGlassMaterial(context,24,false);
		try{
			material.setCornerRadius(24f);
			material.setCornerRadius(18.5f);
			material.setCornerRadius(-1f);
			MapNavigationBackdrop frames=new MapNavigationBackdrop();
			frames.update(new View(context),null);
			material.update(frames);
			material.update(null);
			material.update(frames);
		}finally{ material.dispose(); }
	}

	@Test public void disposeToleratesRepeatedCallsAndLateSource(){
		MapGlassMaterial material=new MapGlassMaterial(context,24,false);
		material.dispose();
		material.update(new MapNavigationBackdrop());
		material.update(null);
		material.dispose();
		material.dispose();
	}
}
