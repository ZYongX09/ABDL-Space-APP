package org.joinmastodon.android.ui.displayitems;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.os.Bundle;
import android.text.SpannableString;
import android.text.TextUtils;
import android.text.style.ImageSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.content.res.ResourcesCompat;

import org.joinmastodon.android.R;
import org.joinmastodon.android.api.requests.qqgroups.QQGroupRequest;
import org.joinmastodon.android.api.session.AccountSessionManager;
import org.joinmastodon.android.api.session.ContentAccessCoordinator;
import org.joinmastodon.android.fragments.qqgroups.QQGroupDetailFragment;
import org.joinmastodon.android.model.QQGroupAttachment;
import org.joinmastodon.android.model.Status;
import org.joinmastodon.android.qqgroups.QQGroupRetirements;
import org.joinmastodon.android.ui.OutlineProviders;
import org.joinmastodon.android.ui.utils.QQGroupAvatarImageDownloader;
import org.joinmastodon.android.ui.utils.UiUtils;
import org.joinmastodon.android.ui.views.MaxWidthFrameLayout;

import me.grishka.appkit.Nav;
import me.grishka.appkit.imageloader.ViewImageLoader;
import me.grishka.appkit.imageloader.requests.ImageLoaderRequest;
import me.grishka.appkit.utils.V;

/** The reviewed QQ group card. It never contains or opens the invitation itself. */
public class QQGroupStatusDisplayItem extends StatusDisplayItem{
	public enum Presentation{ NONE, AVAILABLE, REMOVED }
	private static final int MATCH=ViewGroup.LayoutParams.MATCH_PARENT, WRAP=ViewGroup.LayoutParams.WRAP_CONTENT;

	public final Status status;
	public final String accountID;
	public final Presentation presentation;
	public final QQGroupAttachment group;

	public QQGroupStatusDisplayItem(String parentID, Callbacks callbacks, Context context, Status status, String accountID){
		super(parentID, callbacks, context);
		this.status=status;
		this.accountID=accountID;
		group=status.qqGroup;
		presentation=presentation(group);
	}

	public static Presentation presentation(QQGroupAttachment group){
		if(group==null) return Presentation.NONE;
		if(group.isRemoved()) return Presentation.REMOVED;
		if(group.id==null || group.name==null || group.groupNumber==null || group.type==null) return Presentation.NONE;
		return QQGroupRetirements.isRemoved(group.id) ? Presentation.REMOVED : Presentation.AVAILABLE;
	}

	/** Keep the author's body; only replace the exact generated terminal line on a typed card. */
	public static String contentWithoutFallback(String content, QQGroupAttachment group){
		if(content==null || presentation(group)==Presentation.NONE) return content;
		if(!group.isRemoved()) return group.contentWithoutFallback(content);
		String withoutNotice=stripExactTerminalLine(content, QQGroupAttachment.REMOVED_NOTICE);
		return withoutNotice.equals(content) ? stripExactTerminalLine(content, QQGroupAttachment.FALLBACK) : withoutNotice;
	}

	private static String stripExactTerminalLine(String content, String line){
		String html="<p>"+line+"</p>", plain="\n\n"+line;
		if(content.endsWith(html)) return content.substring(0, content.length()-html.length());
		if(content.endsWith(plain)) return content.substring(0, content.length()-plain.length());
		return content.equals(line) ? "" : content;
	}

	@Override public Type getType(){ return Type.QQ_GROUP; }

	public static class Holder extends StatusDisplayItem.Holder<QQGroupStatusDisplayItem>{
		private final FrameLayout wrapper;
		private final LinearLayout card;
		private QQGroupStatusDisplayItem bound;
		private ContentAccessCoordinator.Owner owner;
		private Runnable unsubscribe;
		private boolean renderedRemoved;

		Holder(Activity activity, ViewGroup parent){
			super(new FrameLayout(activity));
			wrapper=(FrameLayout)itemView;
			MaxWidthFrameLayout widthLimit=new MaxWidthFrameLayout(activity);
			widthLimit.setMaxWidth(V.dp(324));
			wrapper.addView(widthLimit, new FrameLayout.LayoutParams(MATCH, WRAP, Gravity.START));
			card=column(activity);
			widthLimit.addView(card, new FrameLayout.LayoutParams(MATCH, WRAP));
			wrapper.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener(){
				@Override public void onViewAttachedToWindow(View v){ watchRetirement(); }
				@Override public void onViewDetachedFromWindow(View v){ stopWatching(); }
			});
		}

		@Override public void onBind(QQGroupStatusDisplayItem item){
			stopWatching();
			bound=item;
			var session=AccountSessionManager.getInstance().tryGetAccount(item.accountID);
			owner=QQGroupRequest.isSupported(session) ? session.getContentAccessCoordinator().capture() : null;
			wrapper.setPaddingRelative(V.dp(item.fullWidth || item.isQuote ? 16 : 64), 0, V.dp(16), V.dp(8));
			Presentation current=presentation(item.group);
			if(current==Presentation.REMOVED) buildRemoved();
			else if(current==Presentation.AVAILABLE){
				buildAvailable(item);
				if(wrapper.isAttachedToWindow()) watchRetirement();
			}else{
				card.removeAllViews();
				card.setVisibility(View.GONE);
			}
		}

		private void watchRetirement(){
			QQGroupStatusDisplayItem item=bound;
			if(item==null || renderedRemoved || item.group==null || item.group.id==null || unsubscribe!=null) return;
			if(QQGroupRetirements.isRemoved(item.group.id)){
				buildRemoved();
				return;
			}
			unsubscribe=QQGroupRetirements.observe(id->{
				if(bound==item && wrapper.isAttachedToWindow() && id.equals(item.group.id)) buildRemoved();
			});
		}

		private void stopWatching(){
			if(unsubscribe!=null){ unsubscribe.run(); unsubscribe=null; }
		}

		private void buildAvailable(QQGroupStatusDisplayItem item){
			Context context=card.getContext();
			renderedRemoved=false;
			card.removeAllViews();
			card.setVisibility(View.VISIBLE);
			card.setGravity(Gravity.START);
			card.setPadding(0, 0, 0, 0);
			int surface=color(context, R.attr.colorM3Surface), primary=color(context, R.attr.colorM3Primary);
			int bodyFill=blend(surface, color(context, R.attr.colorM3SurfaceVariant), 0.12f);
			int headerFill=blend(bodyFill, primary, 0.11f);
			int railFill=blend(color(context, R.attr.colorM3Background), primary, 0.06f);
			int outline=blend(color(context, R.attr.colorM3OutlineVariant), primary, 0.12f);
			int ink=color(context, R.attr.colorM3OnSurface), muted=color(context, R.attr.colorM3OnSurfaceVariant);
			card.setBackground(rounded(bodyFill, 18));
			GradientDrawable border=rounded(Color.TRANSPARENT, 18);
			border.setStroke(V.dp(1), outline);
			card.setForeground(border);
			card.setOutlineProvider(OutlineProviders.roundedRect(18));
			card.setClipToOutline(true);

			LinearLayout brand=new LinearLayout(context);
			brand.setBackgroundColor(headerFill);
			brand.setGravity(Gravity.CENTER_VERTICAL);
			brand.setPaddingRelative(V.dp(22), 0, V.dp(22), 0);
			ImageView logo=new ImageView(context);
			logo.setImageResource(R.drawable.qq_group_logo);
			logo.setScaleType(ImageView.ScaleType.FIT_CENTER);
			logo.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
			brand.addView(logo, new LinearLayout.LayoutParams(V.dp(68), V.dp(31)));
			TextView kicker=text(context, 13, muted, 400);
			kicker.setText(R.string.qq_group_card_kicker);
			kicker.setGravity(Gravity.END);
			brand.addView(kicker, new LinearLayout.LayoutParams(0, WRAP, 1));
			card.addView(brand, new LinearLayout.LayoutParams(MATCH, V.dp(57)));
			divider(outline);

			LinearLayout identitySection=column(context);
			identitySection.setPaddingRelative(V.dp(22), V.dp(24), V.dp(22), V.dp(26));
			LinearLayout identity=new LinearLayout(context);
			identity.setGravity(Gravity.TOP);
			FrameLayout avatarBox=new FrameLayout(context);
			avatarBox.setBackground(rounded(color(context, R.attr.colorM3SurfaceVariant), 12));
			avatarBox.setClipToOutline(true);
			ImageView placeholder=new ImageView(context);
			placeholder.setImageResource(R.drawable.ic_group_24px);
			placeholder.setColorFilter(muted);
			avatarBox.addView(placeholder, new FrameLayout.LayoutParams(V.dp(34), V.dp(34), Gravity.CENTER));
			ImageView avatar=new ImageView(context);
			avatar.setScaleType(ImageView.ScaleType.CENTER_CROP);
			avatarBox.addView(avatar, new FrameLayout.LayoutParams(MATCH, MATCH));
			identity.addView(avatarBox, new LinearLayout.LayoutParams(V.dp(64), V.dp(64)));
			ImageLoaderRequest request=canAct(item) ? QQGroupAvatarImageDownloader.request(item.accountID, item.group.groupNumber, item.group.avatarUrl, V.dp(64)) : null;
			if(request!=null) ViewImageLoader.load(new ViewImageLoader.Target(){
				@Override public View getView(){ return avatar; }
				@Override public void setImageDrawable(Drawable drawable){
					if(canAct(item) && QQGroupAvatarImageDownloader.accepts(request)) avatar.setImageDrawable(drawable);
				}
			}, null, request, false);

			LinearLayout identityText=column(context);
			identityText.setMinimumHeight(V.dp(68));
			identityText.setGravity(Gravity.CENTER_VERTICAL);
			LinearLayout.LayoutParams identityParams=new LinearLayout.LayoutParams(0, WRAP, 1);
			identityParams.setMarginStart(V.dp(14));
			identity.addView(identityText, identityParams);
			TextView name=text(context, 28, ink, 600);
			name.setText(item.group.name);
			name.setMaxLines(2);
			name.setEllipsize(TextUtils.TruncateAt.END);
			Typeface serif=ResourcesCompat.getFont(context, R.font.noto_serif_sc_semibold);
			if(serif!=null) name.setTypeface(serif);
			lineHeight(name, 35.3f);
			identityText.addView(name, new LinearLayout.LayoutParams(MATCH, WRAP));
			if(item.group.memberCount!=null){
				TextView members=text(context, 15, muted, 400);
				members.setText(context.getString(R.string.qq_group_card_members, item.group.memberCount));
				identityText.addView(members, rowParams(WRAP, WRAP, 7));
			}
			identitySection.addView(identity, new LinearLayout.LayoutParams(MATCH, WRAP));

			if(!TextUtils.isEmpty(item.group.description)){
				TextView description=text(context, 15, muted, 400);
				description.setText(item.group.description);
				description.setMaxLines(2);
				description.setEllipsize(TextUtils.TruncateAt.END);
				lineHeight(description, 24.75f);
				identitySection.addView(description, rowParams(MATCH, WRAP, 18));
			}
			card.addView(identitySection, new LinearLayout.LayoutParams(MATCH, WRAP));
			divider(outline);

			LinearLayout rail=column(context);
			rail.setBackgroundColor(railFill);
			rail.setPaddingRelative(V.dp(22), V.dp(20), V.dp(22), V.dp(24));
			LinearLayout numberRow=new LinearLayout(context);
			numberRow.setGravity(Gravity.CENTER_VERTICAL);
			LinearLayout numberText=column(context);
			LinearLayout.LayoutParams numberParams=new LinearLayout.LayoutParams(0, WRAP, 1);
			numberParams.setMarginEnd(V.dp(12));
			numberRow.addView(numberText, numberParams);
			TextView numberLabel=text(context, 12, muted, 400);
			numberLabel.setText(R.string.qq_group_card_number_label);
			numberText.addView(numberLabel);
			TextView number=text(context, 20, ink, 600);
			number.setText(item.group.groupNumber.replaceAll("(?<=\\d)(?=(\\d{3})+$)", " "));
			number.setSingleLine(true);
			number.setAutoSizeTextTypeUniformWithConfiguration(13, 20, 1, TypedValue.COMPLEX_UNIT_SP);
			number.setFontFeatureSettings("tnum");
			numberText.addView(number, rowParams(MATCH, V.dp(25), 4));
			ImageButton copy=new ImageButton(context);
			copy.setContentDescription(context.getString(R.string.qq_group_card_copy));
			copy.setImageResource(R.drawable.ic_qq_group_copy);
			copy.setColorFilter(primary);
			copy.setScaleType(ImageView.ScaleType.FIT_CENTER);
			copy.setPadding(V.dp(11), V.dp(11), V.dp(11), V.dp(11));
			copy.setStateListAnimator(null);
			copy.setBackgroundTintList(null);
			copy.setBackground(ripple(blend(railFill, primary, 0.10f), 8, primary));
			copy.setOnClickListener(v->{
				if(!canAct(item)) return;
				ClipboardManager clipboard=context.getSystemService(ClipboardManager.class);
				if(clipboard==null) return;
				clipboard.setPrimaryClip(ClipData.newPlainText(context.getString(R.string.qq_group_card_number_label), item.group.groupNumber));
				Toast.makeText(context, R.string.qq_group_card_copied, Toast.LENGTH_SHORT).show();
			});
			numberRow.addView(copy, new LinearLayout.LayoutParams(V.dp(38), V.dp(38)));
			rail.addView(numberRow, new LinearLayout.LayoutParams(MATCH, WRAP));

			boolean dark=UiUtils.isDarkTheme();
			int ctaFill=dark ? primary : blend(color(context, R.attr.colorM3PrimaryContainer), primary, 0.16f);
			int ctaText=color(context, dark ? R.attr.colorM3OnPrimary : R.attr.colorM3OnPrimaryContainer);
			Button details=new Button(context);
			details.setAllCaps(false);
			details.setTextSize(16);
			details.setTypeface(typeface(600));
			details.setTextColor(ctaText);
			details.setGravity(Gravity.CENTER);
			details.setLetterSpacing(0);
			details.setMinHeight(0);
			details.setMinimumHeight(0);
			details.setPadding(0, 0, 0, 0);
			details.setStateListAnimator(null);
			details.setBackgroundTintList(null);
			details.setBackground(ripple(ctaFill, 9, ctaText));
			String label=context.getString(R.string.qq_group_card_details);
			Drawable arrow=context.getDrawable(R.drawable.ic_novel_arrow_right).mutate();
			arrow.setBounds(0, 0, V.dp(18), V.dp(18));
			arrow.setTint(ctaText);
			SpannableString buttonText=new SpannableString(label+"  \uFFFC");
			buttonText.setSpan(new ImageSpan(arrow, 0), buttonText.length()-1, buttonText.length(), 0);
			details.setText(buttonText);
			details.setContentDescription(label);
			details.setOnClickListener(v->open(item));
			rail.addView(details, rowParams(MATCH, V.dp(46), 17));
			card.addView(rail, new LinearLayout.LayoutParams(MATCH, WRAP));
		}

		private void buildRemoved(){
			stopWatching();
			renderedRemoved=true;
			Context context=card.getContext();
			card.removeAllViews();
			card.setVisibility(View.VISIBLE);
			card.setForeground(null);
			card.setBackground(null);
			card.setClipToOutline(false);
			card.setPadding(V.dp(16), V.dp(28), V.dp(16), V.dp(28));
			card.setGravity(Gravity.CENTER);
			ImageView icon=new ImageView(context);
			icon.setImageResource(R.drawable.ic_qq_group_removed);
			icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
			card.addView(icon, new LinearLayout.LayoutParams(V.dp(44), V.dp(44)));
			TextView notice=text(context, 14, color(context, R.attr.colorM3OnSurfaceVariant), 400);
			notice.setGravity(Gravity.CENTER);
			notice.setText(R.string.qq_group_card_removed);
			card.addView(notice, rowParams(MATCH, WRAP, 10));
		}

		private boolean canAct(QQGroupStatusDisplayItem item){
			return bound==item && !renderedRemoved && presentation(item.group)==Presentation.AVAILABLE
					&& owner!=null && owner.sameIdentity() && owner.canDispatch();
		}

		private void open(QQGroupStatusDisplayItem item){
			if(!canAct(item)) return;
			Activity activity=(Activity)wrapper.getContext();
			if(activity.isFinishing() || activity.isDestroyed()) return;
			Bundle args=new Bundle();
			args.putString("account", item.accountID);
			args.putString("groupID", item.group.id);
			Nav.go(activity, QQGroupDetailFragment.class, args);
		}

		private void divider(int color){
			View view=new View(card.getContext());
			view.setBackgroundColor(color);
			card.addView(view, new LinearLayout.LayoutParams(MATCH, V.dp(1)));
		}

		private static TextView text(Context context, int size, int color, int weight){
			TextView text=new TextView(context);
			text.setTextColor(color);
			text.setTextSize(size);
			text.setIncludeFontPadding(false);
			text.setTypeface(typeface(weight));
			return text;
		}

		private static Typeface typeface(int weight){
			if(Build.VERSION.SDK_INT>=28) return Typeface.create(Typeface.DEFAULT, weight, false);
			return weight>=600 ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT;
		}

		private static void lineHeight(TextView text, float sp){
			float px=TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sp, text.getResources().getDisplayMetrics());
			text.setLineSpacing(px-text.getPaint().getFontMetricsInt(null), 1f);
		}

		private static LinearLayout column(Context context){
			LinearLayout layout=new LinearLayout(context);
			layout.setOrientation(LinearLayout.VERTICAL);
			return layout;
		}

		private static LinearLayout.LayoutParams rowParams(int width, int height, int top){
			LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(width, height);
			params.topMargin=V.dp(top);
			return params;
		}

		private static GradientDrawable rounded(int fill, int radius){
			GradientDrawable drawable=new GradientDrawable();
			drawable.setColor(fill);
			drawable.setCornerRadius(V.dp(radius));
			return drawable;
		}

		private static Drawable ripple(int fill, int radius, int ink){
			return new RippleDrawable(ColorStateList.valueOf((ink & 0x00FFFFFF) | 0x1F000000), rounded(fill, radius), rounded(Color.WHITE, radius));
		}

		private static int color(Context context, int attr){ return UiUtils.getThemeColor(context, attr); }
		private static int blend(int base, int tone, float amount){ return UiUtils.alphaBlendColors(base, tone, amount); }
	}
}
