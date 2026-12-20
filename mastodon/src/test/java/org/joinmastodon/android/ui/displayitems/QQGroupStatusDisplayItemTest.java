package org.joinmastodon.android.ui.displayitems;

import static org.junit.Assert.*;

import android.app.Activity;
import android.app.Fragment;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.Layout;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.TextView;

import com.google.gson.Gson;

import org.joinmastodon.android.CompatibilityTestApplication;
import org.joinmastodon.android.GlobalUserPreferences;
import org.joinmastodon.android.MastodonApp;
import org.joinmastodon.android.R;
import org.joinmastodon.android.api.session.AccountSession;
import org.joinmastodon.android.api.session.AccountSessionManager;
import org.joinmastodon.android.fragments.qqgroups.QQGroupDetailFragment;
import org.joinmastodon.android.model.Account;
import org.joinmastodon.android.model.QQGroupAttachment;
import org.joinmastodon.android.model.Status;
import org.joinmastodon.android.model.Token;
import org.joinmastodon.android.qqgroups.QQGroupRetirements;
import org.joinmastodon.android.ui.utils.UiUtils;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.shadows.ShadowLooper;
import org.robolectric.util.ReflectionHelpers;

import java.util.function.Predicate;

import me.grishka.appkit.Nav;
import me.grishka.appkit.utils.V;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=28, qualifiers="en-rUS-w480dp-h852dp-mdpi", application=CompatibilityTestApplication.class,
		shadows={QQGroupStatusDisplayItemTest.Sessions.class, QQGroupStatusDisplayItemTest.RecordingNav.class})
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class QQGroupStatusDisplayItemTest{
	private static final String NUMBER="12345678901234567890", GROUPED="12 345 678 901 234 567 890";

	@Implements(AccountSessionManager.class) public static class Sessions{
		static AccountSession local;
		static String active;
		@Implementation public AccountSession tryGetAccount(String id){ return local!=null && local.getID().equals(id) ? local : null; }
		@Implementation public String getLastActiveAccountID(){ return active; }
	}

	@Implements(Nav.class) public static class RecordingNav{
		static Class<? extends Fragment> destination;
		static Bundle args;
		@Implementation public static void go(Activity activity, Class<? extends Fragment> target, Bundle arguments){
			destination=target;
			args=new Bundle(arguments);
		}
	}

	@Test public void compactCardKeepsTheFullNumberAndSeparateControlsThroughRetirement(){
		MastodonApp.context=RuntimeEnvironment.getApplication();
		V.setApplicationContext(MastodonApp.context);
		var previousTheme=GlobalUserPreferences.theme;
		float previousScale=MastodonApp.context.getResources().getConfiguration().fontScale;
		Sessions.local=ReflectionHelpers.callConstructor(AccountSession.class);
		Sessions.local.domain="api.abdl-space.top";
		Sessions.local.self=new Account();
		Sessions.local.self.id="qq-card-fixture";
		Sessions.local.token=new Token();
		Sessions.local.token.accessToken="fixture-only";
		try{
			checkCard(false, 480, 1f);
			checkCard(true, 320, 2f);
		}finally{
			Sessions.local=null;
			Sessions.active=null;
			RecordingNav.destination=null;
			RecordingNav.args=null;
			GlobalUserPreferences.theme=previousTheme;
			RuntimeEnvironment.setFontScale(previousScale);
		}
	}

	private static void checkCard(boolean dark, int width, float fontScale){
		RuntimeEnvironment.setFontScale(fontScale);
		GlobalUserPreferences.theme=dark ? GlobalUserPreferences.ThemePreference.DARK : GlobalUserPreferences.ThemePreference.LIGHT;
		String account=Sessions.local.getID();
		Sessions.active=account;
		RecordingNav.destination=null;
		RecordingNav.args=null;
		try(ActivityController<Activity> lifecycle=Robolectric.buildActivity(Activity.class)){
			Activity activity=lifecycle.get();
			activity.setTheme(dark ? R.style.Theme_Mastodon_Dark : R.style.Theme_Mastodon_Light);
			lifecycle.setup();
			assertEquals(fontScale, activity.getResources().getConfiguration().fontScale, .001f);
			FrameLayout host=new FrameLayout(activity);
			activity.setContentView(host);
			ShadowLooper.idleMainLooper();
			String id=dark ? "qq-fixture-narrow" : "qq-fixture-wide";
			Status post=new Status();
			post.id="post-"+id;
			// No avatar URL, so a real account owner permits clicks without any external image request.
			post.qqGroup=new Gson().fromJson("""
					{"schema_version":1,"state":"available","id":"%s","name":"Weekend readers",
					 "group_number":"%s","type":"general","member_count":42,"description":"Book chats and weekend reads."}
					""".formatted(id, NUMBER), QQGroupAttachment.class);
			assertNotNull(post.qqGroup);
			var holder=new QQGroupStatusDisplayItem.Holder(activity, host);
			holder.bind(new QQGroupStatusDisplayItem(post.id, new StatusDisplayItem.NoOpCallbacks(activity), activity, post, account));
			host.addView(holder.itemView, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
			View view=holder.itemView;
			view.measure(View.MeasureSpec.makeMeasureSpec(V.dp(width), View.MeasureSpec.EXACTLY),
					View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
			view.layout(0, 0, view.getMeasuredWidth(), view.getMeasuredHeight());

			TextView kicker=text(view, activity.getString(R.string.qq_group_card_kicker));
			ViewGroup header=(ViewGroup)kicker.getParent(), card=(ViewGroup)header.getParent();
			assertEquals(V.dp(Math.min(324, width-80)), card.getWidth());
			assertEquals(V.dp(12), ((GradientDrawable)card.getBackground()).getCornerRadius(), .01f);
			assertEquals(V.dp(38), header.getMinimumHeight());
			assertEquals(ViewGroup.LayoutParams.WRAP_CONTENT, header.getLayoutParams().height);
			assertTrue(header.getHeight()>=V.dp(38));
			assertEquals(V.dp(14), header.getPaddingStart());
			assertNotNull(((ImageView)header.getChildAt(0)).getDrawable());
			assertBrandTint(view, header);
			assertSp(12, kicker);
			assertUnclipped(kicker);

			TextView name=text(card, post.qqGroup.name);
			View avatar=((ViewGroup)name.getParent().getParent()).getChildAt(0);
			assertEquals(V.dp(50), avatar.getWidth());
			assertEquals(avatar.getWidth(), avatar.getHeight());
			assertSp(20, name);
			assertSp(12, text(card, activity.getString(R.string.qq_group_card_members, 42)));
			assertSp(12, text(card, activity.getString(R.string.qq_group_card_number_label)));
			assertSp(14, text(card, post.qqGroup.description));
			TextView number=text(card, GROUPED);
			assertSp(16, number);
			assertUnclipped(number);
			if(fontScale==1f){
				assertEquals(V.dp(38), header.getHeight());
				assertTrue("The default card stays compact", card.getHeight()<V.dp(300));
				assertEquals(1, number.getLineCount());
			}else{
				assertTrue("The full 20-digit number wraps at large text", number.getLineCount()>1);
			}

			ImageButton copy=(ImageButton)action(card, R.string.qq_group_card_copy);
			TextView details=(TextView)action(card, R.string.qq_group_card_details);
			assertNotNull(copy);
			assertNotNull(details);
			assertSp(14, details);
			assertUnclipped(details);
			for(View control:new View[]{copy, details}){
				assertTrue(control.getWidth()>=V.dp(48));
				assertTrue(control.getHeight()>=V.dp(48));
			}
			assertFalse("Only the details control opens group detail", card.performClick());
			assertNull(RecordingNav.destination);
			ClipboardManager clipboard=activity.getSystemService(ClipboardManager.class);
			assertTrue(copy.performClick());
			assertEquals(NUMBER, clipboard.getPrimaryClip().getItemAt(0).getText().toString());
			assertNull(RecordingNav.destination);
			assertTrue(details.performClick());
			assertEquals(QQGroupDetailFragment.class, RecordingNav.destination);
			assertEquals(id, RecordingNav.args.getString("groupID"));
			assertEquals(account, RecordingNav.args.getString("account"));

			Sessions.active="another-account";
			RecordingNav.destination=null;
			clipboard.setPrimaryClip(ClipData.newPlainText("fixture", "unchanged"));
			copy.performClick();
			details.performClick();
			assertEquals("unchanged", clipboard.getPrimaryClip().getItemAt(0).getText().toString());
			assertNull(RecordingNav.destination);
			Sessions.active=account;

			assertTrue(view.isAttachedToWindow());
			host.removeView(view);
			QQGroupRetirements.record(id);
			assertSame(name, text(card, post.qqGroup.name));
			host.addView(view);
			assertNotNull(text(card, activity.getString(R.string.qq_group_card_removed)));
			assertNull(find(card, v->v instanceof TextView t && GROUPED.contentEquals(t.getText())));
			assertNull(action(card, R.string.qq_group_card_copy));
			assertNull(action(card, R.string.qq_group_card_details));
			copy.performClick();
			details.performClick();
			assertEquals("unchanged", clipboard.getPrimaryClip().getItemAt(0).getText().toString());
			assertNull(RecordingNav.destination);
		}
	}

	private static void assertBrandTint(View view, ViewGroup header){
		var context=view.getContext();
		int body=UiUtils.alphaBlendColors(UiUtils.getThemeColor(context, R.attr.colorM3Surface),
				UiUtils.getThemeColor(context, R.attr.colorM3SurfaceVariant), .12f);
		int tint=UiUtils.alphaBlendColors(body, UiUtils.getThemeColor(context, R.attr.colorM3Primary), .11f);
		Rect bounds=new Rect(0, 0, header.getWidth(), header.getHeight());
		((ViewGroup)view).offsetDescendantRectToMyCoords(header, bounds);
		Bitmap bitmap=Bitmap.createBitmap(view.getWidth(), view.getHeight(), Bitmap.Config.ARGB_8888);
		try{
			view.draw(new Canvas(bitmap));
			assertEquals(tint, bitmap.getPixel(bounds.centerX(), bounds.top+V.dp(3)));
		}finally{ bitmap.recycle(); }
	}

	private static void assertSp(int size, TextView text){
		assertEquals(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, size, text.getResources().getDisplayMetrics()),
				text.getTextSize(), .01f);
	}

	private static void assertUnclipped(TextView text){
		Layout layout=text.getLayout();
		assertNotNull(layout);
		int width=text.getWidth()-text.getCompoundPaddingLeft()-text.getCompoundPaddingRight();
		int height=text.getHeight()-text.getCompoundPaddingTop()-text.getCompoundPaddingBottom();
		int lastLine=layout.getLineCount()-1;
		assertTrue(lastLine>=0);
		for(int i=0;i<=lastLine;i++){
			assertEquals(0, layout.getEllipsisCount(i));
			assertTrue(layout.getLineLeft(i)>=-.5f && layout.getLineRight(i)<=width+.5f);
		}
		assertEquals(text.length(), layout.getLineVisibleEnd(lastLine));
		assertTrue(layout.getLineBottom(lastLine)<=height);
	}

	private static TextView text(View view, String value){
		TextView text=(TextView)find(view, v->v instanceof TextView t && value.contentEquals(t.getText()));
		assertNotNull(value, text);
		return text;
	}

	private static View action(View view, int label){
		return find(view, v->TextUtils.equals(view.getResources().getText(label), v.getContentDescription()));
	}

	private static View find(View view, Predicate<View> matches){
		if(matches.test(view)) return view;
		if(view instanceof ViewGroup parent) for(int i=0;i<parent.getChildCount();i++){
			View result=find(parent.getChildAt(i), matches);
			if(result!=null) return result;
		}
		return null;
	}
}
