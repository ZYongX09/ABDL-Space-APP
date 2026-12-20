package org.joinmastodon.android.fragments.qqgroups;

import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.TextUtils;
import android.util.AttributeSet;
import android.view.ContextThemeWrapper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.core.graphics.ColorUtils;
import androidx.core.view.ViewCompat;

import org.joinmastodon.android.GlobalUserPreferences;
import org.joinmastodon.android.R;
import org.joinmastodon.android.ui.utils.UiUtils;

import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;

import me.grishka.appkit.utils.V;

public final class QQGroupDetailView extends FrameLayout{
	private View surface,toolbar,footer,content,info,divider,notice,distribution,assets;
	private View infoRow;
	private ScrollView scroll;
	private QQGroupDetailSkeleton skeleton,pending;
	private QQGroupDetailFlow tags;
	private LinearLayout tiles,links;
	private ImageView avatar,cover,brand,removedIcon;
	private ImageButton back,qr;
	private Button open,apply,retry;
	private TextView title,number,count,copy,description,created,message,distributionTitle,assetsTitle;
	private Palette palette;
	private QQGroupRendered rendered;
	private Consumer<String> assetAction;
	private boolean hasAvatar,settled;

	public QQGroupDetailView(Context context,AttributeSet attrs){ super(context,attrs); }

	@Override protected void onFinishInflate(){
		super.onFinishInflate();
		surface=findViewById(R.id.qq_group_detail_surface);
		toolbar=findViewById(R.id.qq_group_detail_toolbar);
		footer=findViewById(R.id.qq_group_detail_footer);
		scroll=findViewById(R.id.qq_group_detail_scroll);
		content=findViewById(R.id.qq_group_detail_content);
		cover=findViewById(R.id.qq_group_detail_cover);
		brand=findViewById(R.id.qq_group_detail_brand);
		info=findViewById(R.id.qq_group_detail_info);
		divider=findViewById(R.id.qq_group_detail_brand_divider);
		notice=findViewById(R.id.qq_group_detail_notice);
		skeleton=findViewById(R.id.qq_group_detail_skeleton);
		pending=findViewById(R.id.qq_group_detail_pending);
		avatar=findViewById(R.id.qq_group_detail_avatar);
		removedIcon=findViewById(R.id.qq_group_detail_removed_icon);
		back=findViewById(R.id.qq_group_detail_back);
		copy=findViewById(R.id.qq_group_detail_copy);
		qr=findViewById(R.id.qq_group_detail_qr);
		open=findViewById(R.id.qq_group_detail_open);
		apply=findViewById(R.id.qq_group_detail_apply);
		retry=findViewById(R.id.qq_group_detail_retry);
		title=findViewById(R.id.qq_group_detail_title);
		number=findViewById(R.id.qq_group_detail_number);
		count=findViewById(R.id.qq_group_detail_count);
		description=findViewById(R.id.qq_group_detail_description);
		tags=findViewById(R.id.qq_group_detail_tags);
		created=findViewById(R.id.qq_group_detail_created);
		message=findViewById(R.id.qq_group_detail_message);
		distribution=findViewById(R.id.qq_group_detail_distribution);
		distributionTitle=findViewById(R.id.qq_group_detail_distribution_title);
		assets=findViewById(R.id.qq_group_detail_assets);
		assetsTitle=findViewById(R.id.qq_group_detail_assets_title);
		tiles=findViewById(R.id.qq_group_detail_tiles);
		links=findViewById(R.id.qq_group_detail_links);
		infoRow=(View)avatar.getParent();
		pending.setSupplement(true);
		ViewCompat.setAccessibilityHeading(title,true);
		ViewCompat.setAccessibilityHeading(distributionTitle,true);
		ViewCompat.setAccessibilityHeading(assetsTitle,true);
		back.setScaleX(getLayoutDirection()==LAYOUT_DIRECTION_RTL ? -1 : 1);
		open.setSingleLine(true);
		open.setHorizontallyScrolling(false);
		open.setMaxWidth(V.dp(128));
		apply.setMaxLines(2);
		apply.setHorizontallyScrolling(false);
		retry.setHorizontallyScrolling(false);
		configureType();
		refreshPalette();
		clearContent();
	}

	@Override protected void onSizeChanged(int w,int h,int oldw,int oldh){
		super.onSizeChanged(w,h,oldw,oldh);
		sizeCover(w);
	}

	@Override public void onRtlPropertiesChanged(int layoutDirection){
		super.onRtlPropertiesChanged(layoutDirection);
		if(back!=null) back.setScaleX(layoutDirection==LAYOUT_DIRECTION_RTL ? -1 : 1);
	}

	private void configureType(){
		boolean large=getResources().getConfiguration().fontScale>=1.3f;
		title.setMaxLines(large ? Integer.MAX_VALUE : 1);
		title.setEllipsize(large ? null : TextUtils.TruncateAt.END);
		int avatarSize=V.dp(large ? 64 : 88);
		var params=avatar.getLayoutParams();
		if(params.width!=avatarSize || params.height!=avatarSize){ params.width=avatarSize; params.height=avatarSize; avatar.setLayoutParams(params); }
		links.setOrientation(large ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
	}

	private void sizeCover(int width){
		if(cover==null || width<=getPaddingLeft()+getPaddingRight()) return;
		int height=Math.round((width-getPaddingLeft()-getPaddingRight())/1.8f);
		var params=cover.getLayoutParams();
		if(params.height!=height){ params.height=height; cover.setLayoutParams(params); }
	}

	void actions(Runnable backAction,Runnable openAction,Runnable copyAction,Runnable retryAction){
		back.setOnClickListener(v->backAction.run());
		open.setOnClickListener(v->openAction.run());
		apply.setOnClickListener(v->openAction.run());
		copy.setOnClickListener(v->copyAction.run());
		retry.setOnClickListener(v->retryAction.run());
	}

	void setAssetAction(Consumer<String> action){ assetAction=action; }

	void showLoading(){
		clearContent();
		notice.setVisibility(GONE);
		message.setText(null);
		skeleton.setVisibility(VISIBLE);
		scroll.scrollTo(0,0);
	}

	void showNotice(int text,boolean canRetry,boolean retired){
		clearContent();
		skeleton.setVisibility(GONE);
		removedIcon.setVisibility(retired ? VISIBLE : GONE);
		message.setText(text);
		retry.setVisibility(canRetry ? VISIBLE : GONE);
		retry.setEnabled(canRetry);
		notice.setVisibility(VISIBLE);
		scroll.scrollTo(0,0);
	}

	void showRendered(QQGroupRendered data,boolean joinable,boolean settled){
		QQGroupRendered previous=rendered;
		if(previous!=null && !Objects.equals(previous.avatarUrl(),data.avatarUrl())) setAvatar(null);
		if(previous!=null && !Objects.equals(previous.coverUrl(),data.coverUrl())) setCover(null);
		rendered=data;
		this.settled=settled;
		skeleton.setVisibility(GONE);
		notice.setVisibility(GONE);
		retry.setEnabled(false);
		configureType();
		sizeCover(getWidth());
		title.setText(data.name());
		number.setText(getContext().getString(R.string.qq_group_number_display,data.number()));
		setCount(data.memberCount());
		description.setText(data.description());
		description.setVisibility(data.description()==null || data.description().isEmpty() ? GONE : VISIBLE);
		if(avatar.getDrawable()==null) setAvatar(null);
		copy.setEnabled(true);
		open.setVisibility(joinable ? VISIBLE : INVISIBLE);
		open.setEnabled(joinable);
		footer.setVisibility(joinable ? VISIBLE : GONE);
		apply.setEnabled(joinable);
		boolean incomplete=data.distribution().isEmpty() || data.assets().isEmpty();
		pending.setVisibility(!settled && incomplete ? VISIBLE : GONE);
		if(!settled && cover.getDrawable()==null) cover.setVisibility(VISIBLE);
		if(!data.equals(previous)) bindSections();
		content.setVisibility(VISIBLE);
	}

	private void bindSections(){
		if(rendered==null) return;
		Context context=getContext();
		tags.removeAllViews();
		if(rendered.level()!=null) addTag(rendered.level(),true);
		for(String tag:rendered.tags()) addTag(tag,false);
		tags.setVisibility(tags.getChildCount()==0 ? GONE : VISIBLE);
		created.setVisibility(rendered.createdOn()==null ? GONE : VISIBLE);
		created.setText(rendered.createdOn()==null ? null : context.getString(R.string.qq_group_detail_created,rendered.createdOn().replace('-','/')));
		compound(created,R.drawable.ic_fluent_clock_24_regular,palette.muted(),12,0);

		tiles.removeAllViews();
		for(String kind:List.of("gender","region","age")){
			for(QQGroupRendered.Stat stat:rendered.distribution()) if(kind.equals(stat.kind())) addStat(stat);
		}
		distribution.setVisibility(tiles.getChildCount()==0 ? GONE : VISIBLE);

		links.removeAllViews();
		for(String key:List.of("files","albums","highlights")){
			if(!rendered.assets().contains(key)) continue;
			int label=switch(key){
				case "files" -> R.string.qq_group_detail_files;
				case "albums" -> R.string.qq_group_detail_albums;
				default -> R.string.qq_group_detail_highlights;
			};
			int icon=switch(key){
				case "files" -> R.drawable.ic_fluent_folder_open_24_regular;
				case "albums" -> R.drawable.ic_photo_library_wght700_20px;
				default -> R.drawable.ic_fluent_star_20_filled;
			};
			int color=switch(key){ case "files" -> 0xffc28500; case "albums" -> palette.link(); default -> palette.dark() ? 0xff61dcb5 : 0xff008762; };
			TextView view=label(context.getString(label),12,palette.ink());
			view.setMinHeight(V.dp(48));
			view.setBackground(new RippleDrawable(ColorStateList.valueOf(ColorUtils.setAlphaComponent(palette.ink(),32)),null,shape(Color.WHITE,6)));
			view.setGravity(Gravity.CENTER);
			view.setCompoundDrawablePadding(V.dp(4));
			view.setPadding(V.dp(5),V.dp(4),V.dp(5),V.dp(4));
			compound(view,icon,color,13,R.drawable.ic_fluent_chevron_right_20_regular);
			view.setOnClickListener(v->{ if(assetAction!=null && rendered!=null && settled) assetAction.accept(key); });
			var size=links.getOrientation()==LinearLayout.VERTICAL ? new LinearLayout.LayoutParams(-1,-2) : new LinearLayout.LayoutParams(0,-2,1);
			links.addView(view,size);
		}
		assets.setVisibility(links.getChildCount()==0 ? GONE : VISIBLE);
	}

	private TextView label(String value,int sp,int color){
		TextView result=new TextView(getContext());
		result.setTextColor(color);
		result.setTextSize(sp);
		result.setText(value);
		return result;
	}

	private void addTag(String label,boolean level){
		TextView item=label(label,12,level ? palette.link() : palette.ink());
		item.setPadding(V.dp(8),V.dp(5),V.dp(8),V.dp(5));
		var border=shape(palette.surface(),5);
		border.setStroke(V.dp(1),palette.line());
		item.setBackground(border);
		tags.addView(item,new ViewGroup.LayoutParams(-2,-2));
	}

	private void addStat(QQGroupRendered.Stat stat){
		var tile=new LinearLayout(getContext());
		tile.setOrientation(LinearLayout.VERTICAL);
		tile.setGravity(Gravity.CENTER);
		tile.setPadding(V.dp(2),V.dp(10),V.dp(2),V.dp(10));
		tile.setBackground(shape(palette.tile(),8));
		boolean gender=stat.kind().equals("gender");
		int ink=gender ? (palette.dark() ? 0xffff9de4 : 0xffa40075) : palette.ink();
		var value=label((gender ? stat.text().startsWith("男生") ? "♂ " : "♀ " : "")+stat.label(),18,ink);
		value.setGravity(Gravity.CENTER);
		if(!gender) compound(value,stat.kind().equals("region") ? R.drawable.ic_fluent_location_24_regular : R.drawable.ic_fluent_person_24_regular,ink,14,0);
		var detail=label(stat.text(),11,palette.muted());
		detail.setPadding(0,V.dp(4),0,0);
		detail.setGravity(Gravity.CENTER);
		tile.addView(value,new LinearLayout.LayoutParams(-2,-2));
		tile.addView(detail,new LinearLayout.LayoutParams(-2,-2));
		var lp=new LinearLayout.LayoutParams(0,-1,1);
		if(tiles.getChildCount()>0) lp.setMarginStart(V.dp(2));
		tiles.addView(tile,lp);
	}

	void setCount(Integer members){
		String text=members==null ? getContext().getString(R.string.qq_group_detail_count_unknown) : getContext().getString(R.string.qq_group_detail_members,members);
		count.setText(text);
		compound(count,members==null ? 0 : R.drawable.ic_group_24px,palette.muted(),14,0);
	}

	void setAvatar(Drawable drawable){
		avatar.setScaleType(drawable==null ? ImageView.ScaleType.CENTER : ImageView.ScaleType.CENTER_CROP);
		avatar.setImageDrawable(drawable==null ? icon(R.drawable.ic_group_24px,palette.muted(),24) : drawable);
		hasAvatar=drawable!=null;
	}

	void setCover(Drawable drawable){
		cover.setImageDrawable(drawable);
		cover.setVisibility(drawable==null ? GONE : VISIBLE);
	}

	void setQr(Drawable drawable,Runnable onTap){
		boolean allowed=drawable!=null && onTap!=null;
		qr.setVisibility(allowed ? VISIBLE : GONE);
		qr.setEnabled(allowed);
		qr.setOnClickListener(allowed ? v->onTap.run() : null);
	}

	void clear(){
		clearContent();
		skeleton.setVisibility(GONE);
		notice.setVisibility(GONE);
		message.setText(null);
	}

	private void clearContent(){
		rendered=null;
		settled=false;
		content.setVisibility(GONE);
		footer.setVisibility(GONE);
		open.setVisibility(INVISIBLE);
		open.setEnabled(false);
		apply.setEnabled(false);
		copy.setEnabled(false);
		retry.setEnabled(false);
		title.setText(null);
		number.setText(null);
		count.setText(null);
		description.setText(null);
		created.setText(null);
		tags.removeAllViews();
		tiles.removeAllViews();
		links.removeAllViews();
		pending.setVisibility(GONE);
		avatar.setImageDrawable(null);
		hasAvatar=false;
		setCover(null);
		setQr(null,null);
	}

	boolean refreshPalette(){
		Context context=getContext();
		boolean dark=switch(GlobalUserPreferences.theme){
			case DARK -> true;
			case LIGHT -> false;
			case AUTO -> (getResources().getConfiguration().uiMode&Configuration.UI_MODE_NIGHT_MASK)==Configuration.UI_MODE_NIGHT_YES;
		};
		boolean hostDark=ColorUtils.calculateLuminance(color(context,R.attr.colorM3Surface))<=.5;
		if(dark!=hostDark){
			int theme=UiUtils.getThemeForUserPreference(context,dark ? GlobalUserPreferences.ThemePreference.DARK : GlobalUserPreferences.ThemePreference.LIGHT);
			context=new ContextThemeWrapper(context,theme);
		}
		var next=new Palette(dark,dark ? color(context,R.attr.colorM3Surface) : Color.WHITE,dark ? color(context,R.attr.colorM3Background) : 0xfff0f0f2,
				color(context,R.attr.colorM3OnSurface),color(context,R.attr.colorM3OnSurfaceVariant),color(context,R.attr.colorM3OutlineVariant),
				dark ? color(context,R.attr.colorM3SurfaceVariant) : 0xfff5f5f5,dark ? 0xff8ad2ff : 0xff006da6);
		if(next.equals(palette)) return false;
		palette=next;
		setBackgroundColor(next.surface());
		surface.setBackgroundColor(ColorUtils.setAlphaComponent(next.surface(),255));
		scroll.setBackgroundColor(next.background());
		toolbar.setBackgroundColor(next.surface());
		footer.setBackgroundColor(next.surface());
		info.setBackgroundColor(next.surface());
		infoRow.setBackgroundColor(next.surface());
		notice.setBackgroundColor(next.surface());
		distribution.setBackgroundColor(next.surface());
		assets.setBackgroundColor(next.surface());
		divider.setBackgroundColor(next.line());
		cover.setBackgroundColor(next.tile());
		brand.setBackground(null);
		brand.setImageResource(dark ? R.drawable.qq_group_detail_logo_dark : R.drawable.qq_group_logo);
		avatar.setBackgroundColor(next.tile());
		if(!hasAvatar && rendered!=null) setAvatar(null);
		back.setImageTintList(ColorStateList.valueOf(next.ink()));
		qr.setImageTintList(ColorStateList.valueOf(next.ink()));
		removedIcon.setImageTintList(ColorStateList.valueOf(next.muted()));
		title.setTextColor(next.ink());
		number.setTextColor(next.ink());
		count.setTextColor(next.muted());
		description.setTextColor(next.ink());
		created.setTextColor(next.muted());
		distributionTitle.setTextColor(next.ink());
		assetsTitle.setTextColor(next.ink());
		message.setTextColor(next.ink());
		copy.setTextColor(next.ink());
		compound(copy,R.drawable.ic_qq_group_copy,next.ink(),11,0);
		var copyBorder=shape(next.surface(),4);
		copyBorder.setStroke(V.dp(1),next.line());
		copy.setBackground(new RippleDrawable(ColorStateList.valueOf(ColorUtils.setAlphaComponent(next.ink(),40)),
				new InsetDrawable(copyBorder,1,V.dp(14),1,V.dp(14)),shape(Color.WHITE,5)));
		button(open,0xff0076b9,Color.WHITE,24,6);
		button(apply,0xff0076b9,Color.WHITE,14,0);
		button(retry,next.tile(),next.ink(),22,0);
		int highlight=UiUtils.alphaBlendColors(next.tile(),next.ink(),.12f);
		skeleton.setColors(next.surface(),next.tile(),highlight);
		pending.setColors(next.surface(),next.tile(),highlight);
		if(rendered!=null){ setCount(rendered.memberCount()); bindSections(); }
		return true;
	}

	boolean wantsLightBars(){ return palette!=null && !palette.dark(); }

	private void compound(TextView view,int start,int ink,int size,int end){
		view.setCompoundDrawablesRelative(start==0 ? null : icon(start,ink,size),null,end==0 ? null : icon(end,palette.muted(),size),null);
	}

	private Drawable icon(int id,int ink,int size){
		Drawable image=getContext().getDrawable(id).mutate();
		image.setTint(ink);
		image.setBounds(0,0,V.dp(size),V.dp(size));
		return image;
	}

	private static void button(Button view,int surface,int ink,int radius,int verticalInset){
		Drawable fill=shape(surface,radius),mask=shape(Color.WHITE,radius);
		if(verticalInset>0){
			int inset=V.dp(verticalInset);
			fill=new InsetDrawable(fill,0,inset,0,inset);
			mask=new InsetDrawable(mask,0,inset,0,inset);
		}
		view.setBackgroundTintList(null);
		view.setBackground(new RippleDrawable(ColorStateList.valueOf(ColorUtils.setAlphaComponent(ink,40)),fill,mask));
		view.setTextColor(ink);
		view.setElevation(0);
		view.setStateListAnimator(null);
	}

	private static GradientDrawable shape(int color,int radius){
		GradientDrawable drawable=new GradientDrawable();
		drawable.setColor(color);
		drawable.setCornerRadius(V.dp(radius));
		return drawable;
	}

	private static int color(Context context,int attr){ return UiUtils.getThemeColor(context,attr); }

	private record Palette(boolean dark,int surface,int background,int ink,int muted,int line,int tile,int link){}
}
