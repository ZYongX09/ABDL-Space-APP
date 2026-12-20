package org.joinmastodon.android.fragments.qqgroups;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Fragment;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.RadioButton;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.graphics.ColorUtils;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import org.joinmastodon.android.MainActivity;
import org.joinmastodon.android.R;
import org.joinmastodon.android.api.MastodonErrorResponse;
import org.joinmastodon.android.api.requests.qqgroups.QQGroupProvince;
import org.joinmastodon.android.api.requests.qqgroups.QQGroupRequest;
import org.joinmastodon.android.api.session.AccountSession;
import org.joinmastodon.android.api.session.AccountSessionManager;
import org.joinmastodon.android.api.session.ContentAccessCoordinator;
import org.joinmastodon.android.model.Token;
import org.joinmastodon.android.qqgroups.QQGroupSource;
import org.joinmastodon.android.security.AppSecurity;
import org.joinmastodon.android.ui.glass.coloros.shape.AvatarSuperellipse;
import org.joinmastodon.android.ui.navigation.StackBackActivity;
import org.joinmastodon.android.ui.utils.UiUtils;

import java.io.IOException;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

import me.grishka.appkit.Nav;
import me.grishka.appkit.api.Callback;
import me.grishka.appkit.api.ErrorResponse;
import me.grishka.appkit.fragments.WindowInsetsAwareFragment;
import me.grishka.appkit.utils.V;
import okhttp3.Call;

/** Two-step filing: explicitly read the QQ invite, then review and submit. */
public class QQGroupPublishFragment extends Fragment implements WindowInsetsAwareFragment{
	private static final class Review{
		final QQGroupSource.Page page;
		final ContentAccessCoordinator.Owner grant;
		final String type;
		String link, name, number, province;

		Review(QQGroupSource.Page page, ContentAccessCoordinator.Owner grant, String type){
			this.page=page;
			this.grant=grant;
			this.type=type;
			link=page.finalUrl;
			name=page.observation.name;
			number=page.observation.groupNumber;
			province=QQGroupRequest.LOCAL.equals(type) ? QQGroupProvince.inferOrBeijing(name) : null;
		}

		boolean linkMatches(){ return page.finalUrl.equals(link.trim()); }

		QQGroupRequest.SubmissionInput input(){
			var original=page.observation;
			return new QQGroupRequest.SubmissionInput(page.finalUrl, name.trim(), number.trim(), type, province,
					original.memberCount, original.description, original.avatarUrl);
		}
	}

	private record Attempt(QQGroupRequest.SubmissionInput input, UUID key){}

	private String account, type, draft="";
	private AccountSession session;
	private Token token;
	private String credential;
	private ContentAccessCoordinator access;
	private ContentAccessCoordinator.Cancelable accessSubscription;
	private ExecutorService executor;
	private ReadTask read;
	private Review review;
	private QQGroupRequest<QQGroupRequest.SubmissionResult> submission;
	private Attempt attempt;
	private int message;
	private final Runnable reviewBackAction=this::previousStep;

	private LinearLayout root, body, footer;
	private ScrollView scroll;
	private ProgressBar headerProgress;
	private TextView stepLabel, error, readHint, readIndicator;
	private Button primary, previous, paste;
	private ImageButton clear;
	private TypeCard general, local;
	private AlertDialog provinceDialog;

	@Override public void onCreate(Bundle state){
		super.onCreate(state);
		// Retain the current form and exact retry key across view recreation, not in saved-instance state.
		setRetainInstance(true);
		account=getArguments()==null ? null : getArguments().getString("account");
		session=account==null ? null : AccountSessionManager.getInstance().tryGetAccount(account);
		if(QQGroupRequest.isSupported(session)){
			token=session.token;
			credential=token==null ? null : token.accessToken;
			access=session.getContentAccessCoordinator();
		}
	}

	@Override public View onCreateView(LayoutInflater inflater, ViewGroup container, Bundle state){
		Context context=inflater.getContext();
		root=column(context);
		root.setFocusableInTouchMode(true);
		root.setBackgroundColor(color(context, R.attr.colorM3Background));
		root.addView(makeHeader(context));

		scroll=new ScrollView(context);
		root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
		body=column(context);
		body.setPadding(V.dp(20), V.dp(20), V.dp(20), V.dp(16));
		scroll.addView(body, new ScrollView.LayoutParams(-1, -2));

		footer=column(context);
		footer.setPadding(V.dp(20), V.dp(8), V.dp(20), V.dp(12));
		root.addView(footer);
		executor=Executors.newSingleThreadExecutor();
		if(review!=null && !review.grant.canRead()) review=null;
		render();
		ViewCompat.requestApplyInsets(root);
		return root;
	}

	@Override public void onViewCreated(View view, Bundle state){
		super.onViewCreated(view, state);
		if(access!=null) accessSubscription=access.observe(snapshot->syncAccess());
	}

	@Override public void onApplyWindowInsets(WindowInsets insets){
		// AppKit's stack container consumes system insets after forwarding the unconsumed values here.
		if(root==null) return;
		Insets padding=WindowInsetsCompat.toWindowInsetsCompat(insets, root).getInsets(
				WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout() | WindowInsetsCompat.Type.ime());
		root.setPadding(padding.left, padding.top, padding.right, padding.bottom);
	}

	@Override public boolean wantsLightStatusBar(){
		return ColorUtils.calculateLuminance(color(getActivity(), R.attr.colorM3Background))>.5;
	}

	@Override public boolean wantsLightNavigationBar(){ return wantsLightStatusBar(); }

	private LinearLayout makeHeader(Context context){
		LinearLayout header=new LinearLayout(context);
		header.setGravity(Gravity.CENTER_VERTICAL);
		header.setPadding(V.dp(12), V.dp(3), V.dp(12), V.dp(3));
		ImageButton back=iconButton(context, R.drawable.ic_fluent_chevron_left_24_regular, R.attr.colorM3OnSurface, R.string.back);
		back.setOnClickListener(v->{ if(isCurrentPage()) getActivity().onBackPressed(); });
		header.addView(back, new LinearLayout.LayoutParams(V.dp(48), V.dp(48)));
		LinearLayout steps=column(context);
		steps.setPadding(V.dp(16), 0, V.dp(16), 0);
		header.addView(steps, new LinearLayout.LayoutParams(0, -2, 1));
		headerProgress=new ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal);
		headerProgress.setMax(2);
		headerProgress.setProgressTintList(ColorStateList.valueOf(color(context, R.attr.colorM3OnSurface)));
		headerProgress.setProgressBackgroundTintList(ColorStateList.valueOf(color(context, R.attr.colorM3OutlineVariant)));
		headerProgress.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
		steps.addView(headerProgress, new LinearLayout.LayoutParams(-1, V.dp(4)));
		stepLabel=text(context, 12, R.attr.colorM3OnSurfaceVariant, false);
		stepLabel.setGravity(Gravity.CENTER);
		steps.addView(stepLabel, gap(4));
		header.addView(new View(context), new LinearLayout.LayoutParams(V.dp(48), 1));
		return header;
	}

	private void render(){
		boolean reviewing=review!=null;
		root.requestFocus();
		body.removeAllViews();
		footer.removeAllViews();
		general=local=null;
		paste=null;
		clear=null;
		readHint=readIndicator=null;
		previous=null;
		scroll.scrollTo(0, 0);
		headerProgress.setProgress(reviewing ? 2 : 1);
		stepLabel.setText(getString(R.string.qq_group_publish_step, reviewing ? 2 : 1));
		Context context=body.getContext();
		TextView title=text(context, 24, R.attr.colorM3OnSurface, true);
		title.setText(reviewing ? R.string.qq_group_publish_review_title : R.string.qq_group_publish_enter_title);
		ViewCompat.setAccessibilityHeading(title, true);
		body.addView(title);
		TextView subtitle=text(context, 14, R.attr.colorM3OnSurfaceVariant, false);
		subtitle.setText(reviewing ? R.string.qq_group_publish_review_subtitle : R.string.qq_group_publish_enter_subtitle);
		body.addView(subtitle, gap(6));
		if(reviewing) renderReview(context, review);
		else renderEntry(context);

		error=text(context, 13, R.attr.colorM3Error, false);
		error.setGravity(Gravity.CENTER);
		error.setPadding(0, 0, 0, V.dp(8));
		error.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
		footer.addView(error);
		primary=button(context, R.attr.colorM3OnPrimary);
		primary.setMinHeight(V.dp(50));
		primary.setTextColor(new ColorStateList(new int[][]{new int[]{-android.R.attr.state_enabled}, new int[0]},
				new int[]{color(context, R.attr.colorM3OnPrimaryContainer), color(context, R.attr.colorM3OnPrimary)}));
		primary.setOnClickListener(v->{ if(reviewing) submit(); else startRead(); });
		footer.addView(primary, gap(0));
		if(reviewing){
			previous=button(context, R.attr.colorM3OnSurfaceVariant);
			previous.setText(R.string.qq_group_publish_previous);
			previous.setBackground(selectable(context));
			previous.setOnClickListener(v->previousStep());
			footer.addView(previous, gap(2));
		}else{
			readHint=text(context, 12, R.attr.colorM3OnSurfaceVariant, false);
			readHint.setGravity(Gravity.CENTER);
			footer.addView(readHint, gap(8));
		}
		updateActions();
		if(getActivity() instanceof StackBackActivity stack) stack.refreshBackCallbacks();
	}

	private void renderEntry(Context context){
		LinearLayout row=fieldRow(context);
		ImageView linkIcon=icon(context, R.drawable.ic_link_24px, R.attr.colorM3OnSurfaceVariant);
		row.addView(linkIcon, new LinearLayout.LayoutParams(V.dp(22), V.dp(22)));
		EditText field=edit(context, draft, InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
		field.setHint(R.string.qq_group_publish_link_placeholder);
		row.addView(field, new LinearLayout.LayoutParams(0, -2, 1));
		paste=button(context, R.attr.colorM3Primary);
		paste.setText(R.string.qq_group_publish_paste);
		paste.setBackground(selectable(context));
		paste.setOnClickListener(v->pasteLink(field));
		row.addView(paste);
		clear=iconButton(context, R.drawable.ic_close_20px, R.attr.colorM3OnSurfaceVariant, R.string.clear);
		clear.setOnClickListener(v->field.setText(""));
		row.addView(clear, new LinearLayout.LayoutParams(V.dp(48), V.dp(48)));
		addField(R.string.qq_group_publish_link, row, field, 22);
		watch(field, value->{
			draft=value;
			cancelRead();
			message=0;
			updateActions();
		});

		addLabel(R.string.qq_group_filter_type, null, 22);
		general=new TypeCard(context, QQGroupRequest.GENERAL, R.drawable.ic_group_24px, R.string.qq_group_type_general, R.string.qq_group_publish_general_hint);
		local=new TypeCard(context, QQGroupRequest.LOCAL, R.drawable.ic_fluent_location_24_regular, R.string.qq_group_type_local, R.string.qq_group_publish_local_hint);
		body.addView(general, gap(8));
		body.addView(local, gap(8));

		LinearLayout help=new LinearLayout(context);
		help.setPadding(V.dp(14), V.dp(12), V.dp(14), V.dp(12));
		help.setBackground(outline(context, R.attr.colorM3PrimaryContainer, 14, R.attr.colorM3OutlineVariant));
		help.addView(icon(context, R.drawable.ic_info_24px, R.attr.colorM3Primary), new LinearLayout.LayoutParams(V.dp(20), V.dp(20)));
		LinearLayout copy=column(context);
		copy.setPaddingRelative(V.dp(10), 0, 0, 0);
		TextView title=text(context, 14, R.attr.colorM3OnPrimaryContainer, true);
		title.setText(R.string.qq_group_publish_help_title);
		copy.addView(title);
		TextView details=text(context, 13, R.attr.colorM3OnPrimaryContainer, false);
		details.setText(R.string.qq_group_publish_help_body);
		copy.addView(details, gap(4));
		help.addView(copy, new LinearLayout.LayoutParams(0, -2, 1));
		body.addView(help, gap(22));
	}

	private void renderReview(Context context, Review model){
		LinearLayout card=new LinearLayout(context);
		card.setGravity(Gravity.CENTER_VERTICAL);
		card.setPadding(V.dp(14), V.dp(16), V.dp(14), V.dp(16));
		card.setBackground(outline(context, R.attr.colorM3PrimaryContainer, 14, R.attr.colorM3OutlineVariant));
		card.addView(checkerboard(context), new LinearLayout.LayoutParams(V.dp(52), V.dp(52)));
		LinearLayout original=column(context);
		original.setPaddingRelative(V.dp(12), 0, V.dp(8), 0);
		card.addView(original, new LinearLayout.LayoutParams(0, -2, 1));
		TextView originalName=text(context, 17, R.attr.colorM3OnPrimaryContainer, true);
		originalName.setText(model.page.observation.name);
		originalName.setMaxLines(2);
		originalName.setEllipsize(TextUtils.TruncateAt.END);
		original.addView(originalName);
		TextView originalNumber=text(context, 12, R.attr.colorM3OnPrimaryContainer, false);
		originalNumber.setText(getString(R.string.qq_group_number_display, model.page.observation.groupNumber));
		original.addView(originalNumber, gap(4));

		LinearLayout badges=column(context);
		badges.setGravity(Gravity.END);
		TextView typePill=text(context, 12, R.attr.colorM3OnPrimaryContainer, true);
		typePill.setText(QQGroupRequest.LOCAL.equals(model.type) ? R.string.qq_group_type_local : R.string.qq_group_type_general);
		typePill.setBackground(outline(context, R.attr.colorM3Surface, 18, 0));
		typePill.setTextColor(color(context, R.attr.colorM3OnSurface));
		typePill.setPadding(V.dp(10), V.dp(5), V.dp(10), V.dp(5));
		badges.addView(typePill);
		readIndicator=text(context, 11, R.attr.colorM3OnPrimaryContainer, false);
		readIndicator.setText(R.string.qq_group_publish_read_label);
		Drawable check=tinted(context, R.drawable.ic_novel_circle_check, R.attr.colorM3Primary);
		check.setBounds(0, 0, V.dp(14), V.dp(14));
		readIndicator.setCompoundDrawablesRelative(check, null, null, null);
		readIndicator.setCompoundDrawablePadding(V.dp(4));
		LinearLayout.LayoutParams readParams=new LinearLayout.LayoutParams(-2, -2);
		readParams.topMargin=V.dp(6);
		badges.addView(readIndicator, readParams);
		card.addView(badges);
		body.addView(card, gap(22));

		int textInput=InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES;
		addReviewEdit(context, R.string.qq_group_publish_link, model.link, InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI, val->model.link=val);
		addReviewEdit(context, R.string.qq_group_publish_name, model.name, textInput, val->model.name=val);
		addReviewEdit(context, R.string.qq_group_publish_number, model.number, InputType.TYPE_CLASS_NUMBER, val->model.number=val);
		if(QQGroupRequest.LOCAL.equals(model.type)){
			TextView region=button(context, R.attr.colorM3OnSurface);
			region.setTypeface(Typeface.DEFAULT);
			region.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
			region.setTextSize(15);
			region.setPaddingRelative(V.dp(12), 0, V.dp(12), 0);
			region.setText(QQGroupProvince.name(model.province));
			region.setCompoundDrawablesRelativeWithIntrinsicBounds(null, null,
					tinted(context, R.drawable.ic_fluent_chevron_down_16_regular, R.attr.colorM3OnSurfaceVariant), null);
			region.setBackground(new RippleDrawable(ripple(context), outline(context, R.attr.colorM3Surface, 12, R.attr.colorM3OutlineVariant), null));
			region.setOnClickListener(v->chooseProvince(model, region));
			addField(R.string.qq_group_publish_province, region, region, 14);
		}
	}

	private static View checkerboard(Context context){
		int light=color(context, R.attr.colorM3Surface);
		int dark=color(context, R.attr.colorM3OutlineVariant);
		View placeholder=new View(context){
			private final Paint paint=new Paint();
			private final Path avatarPath=new Path();
			@Override protected void onSizeChanged(int w,int h,int oldw,int oldh){
				AvatarSuperellipse.setPath(avatarPath,0,0,w,h);
			}
			@Override protected void onDraw(Canvas canvas){
				int save=canvas.save();
				canvas.clipPath(avatarPath);
				canvas.drawColor(light);
				paint.setColor(dark);
				float cell=getWidth()/6f;
				for(int y=0; y<6; y++)
					for(int x=y%2; x<6; x+=2) canvas.drawRect(x*cell, y*cell, (x+1)*cell, (y+1)*cell, paint);
				canvas.restoreToCount(save);
			}
		};
		placeholder.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
		return placeholder;
	}

	private void addReviewEdit(Context context, int label, String value, int inputType, Consumer<String> save){
		LinearLayout row=fieldRow(context);
		EditText field=edit(context, value, inputType);
		row.addView(field, new LinearLayout.LayoutParams(0, -2, 1));
		row.addView(icon(context, R.drawable.ic_edit_24px, R.attr.colorM3OnSurfaceVariant), new LinearLayout.LayoutParams(V.dp(22), V.dp(22)));
		row.setPaddingRelative(0, 0, V.dp(12), 0);
		row.setOnClickListener(v->{
			if(field.requestFocus()) context.getSystemService(InputMethodManager.class).showSoftInput(field, InputMethodManager.SHOW_IMPLICIT);
		});
		row.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
		addField(label, row, field, 14);
		watch(field, text->{ save.accept(text); message=0; updateActions(); });
	}

	private void updateActions(){
		if(root==null) return;
		Context context=root.getContext();
		boolean allowed=sameIdentity() && access.isOpen();
		boolean enabled;
		int status=message;
		if(review==null){
			boolean ready=!draft.isBlank() && type!=null;
			enabled=allowed && ready && read==null;
			primary.setText(read!=null ? R.string.qq_group_publish_reading : R.string.qq_group_publish_read);
			readHint.setText(ready ? R.string.qq_group_publish_read_ready_hint : R.string.qq_group_publish_read_pending_hint);
			paste.setVisibility(draft.isEmpty() ? View.VISIBLE : View.GONE);
			clear.setVisibility(draft.isEmpty() ? View.GONE : View.VISIBLE);
			paste.setEnabled(allowed);
			general.update();
			local.update();
		}else{
			boolean matches=review.linkMatches();
			enabled=allowed && submission==null && matches;
			readIndicator.setVisibility(matches ? View.VISIBLE : View.INVISIBLE);
			previous.setEnabled(submission==null);
			boolean retry=matches && attempt!=null && attempt.input.equals(review.input());
			primary.setText(submission!=null ? R.string.qq_group_publish_submitting : retry ? R.string.qq_group_publish_submit_retry : R.string.qq_group_publish_submit);
			if(!matches) status=R.string.qq_group_publish_link_changed;
		}
		if(!allowed) status=sameIdentity() ? R.string.content_access_unavailable : R.string.qq_group_account_unavailable;
		primary.setEnabled(enabled);
		primary.setBackground(new RippleDrawable(ripple(context),
				outline(context, enabled ? R.attr.colorM3Primary : R.attr.colorM3PrimaryContainer, 28, 0), null));
		if(status!=0) error.setText(status);
		error.setVisibility(status==0 ? View.GONE : View.VISIBLE);
	}

	private void pasteLink(EditText field){
		if(grantForAction()==null) return;
		cancelRead();
		ClipboardManager clipboard=field.getContext().getSystemService(ClipboardManager.class);
		ClipData clip=clipboard==null ? null : clipboard.getPrimaryClip();
		CharSequence text=clip==null || clip.getItemCount()==0 ? null : clip.getItemAt(0).getText();
		List<String> links=linksFrom(text==null ? "" : text.toString());
		if(links.size()==1){
			field.setText(links.get(0));
			field.setSelection(field.length());
		}else{
			showMessage(links.isEmpty() ? R.string.qq_group_publish_link_invalid : R.string.qq_group_publish_link_multiple);
		}
	}

	private static List<String> linksFrom(String input){
		String whole=input.trim();
		return QQGroupSource.validShareUrl(whole) ? List.of(whole) : QQGroupSource.extractLinks(input);
	}

	private void startRead(){
		var grant=grantForAction();
		if(grant==null || read!=null || review!=null || type==null) return;
		List<String> links=linksFrom(draft);
		if(links.size()!=1){
			showMessage(links.isEmpty() ? R.string.qq_group_publish_link_invalid : R.string.qq_group_publish_link_multiple);
			return;
		}
		hideKeyboard();
		read=new ReadTask(links.get(0), type, grant);
		message=0;
		updateActions();
		executor.execute(read);
	}

	private final class ReadTask implements Runnable{
		final String url, type;
		final ContentAccessCoordinator.Owner grant;
		private volatile boolean canceled;
		private Call call;

		ReadTask(String url, String type, ContentAccessCoordinator.Owner grant){
			this.url=url;
			this.type=type;
			this.grant=grant;
		}

		private synchronized void track(Call next){
			// Track every hop, including one created concurrently with cancellation.
			if(canceled || !grant.canRead()) next.cancel();
			else call=next;
		}

		synchronized void cancel(){
			canceled=true;
			if(call!=null) call.cancel();
		}

		@Override public void run(){
			QQGroupSource.Page result=null;
			try{
				if(!canceled && grant.canRead()) result=QQGroupSource.readPage(url, this::track);
			}catch(IOException | RuntimeException ignored){ /* Do not log the signed invite URL. */ }
			QQGroupSource.Page page=result;
			if(!canceled) UiUtils.runOnUiThread(()->finishRead(this, page));
		}
	}

	private void finishRead(ReadTask task, QQGroupSource.Page page){
		if(read!=task) return;
		read=null;
		if(!isCurrentPage() || !task.grant.canRead()){
			syncAccess();
			return;
		}
		if(page==null || !QQGroupSource.validShareUrl(page.finalUrl)){
			showMessage(R.string.qq_group_publish_read_failed);
			return;
		}
		switch(page.observation.state){
			case SUSPECTED -> showMessage(R.string.qq_group_publish_read_suspected);
			case UNAVAILABLE -> showMessage(R.string.qq_group_publish_read_unavailable);
			case AVAILABLE -> {
				review=new Review(page, task.grant, task.type);
				message=0;
				hideKeyboard();
				render();
			}
		}
	}

	private void submit(){
		Review model=review;
		if(model==null || submission!=null || grantForAction()==null || !model.grant.canRead() || !model.linkMatches()) return;
		var input=model.input();
		if(!QQGroupRequest.isName(input.name())){ showMessage(R.string.qq_group_publish_name_invalid); return; }
		if(!QQGroupRequest.isGroupNumber(input.groupNumber())){ showMessage(R.string.qq_group_publish_number_invalid); return; }
		if(QQGroupRequest.LOCAL.equals(input.type()) && QQGroupProvince.name(input.province())==null){
			showMessage(R.string.qq_group_publish_province);
			return;
		}
		if(attempt==null || !attempt.input.equals(input)) attempt=new Attempt(input, UUID.randomUUID());
		QQGroupRequest<QQGroupRequest.SubmissionResult> request;
		try{
			request=QQGroupRequest.submit(attempt.key, input);
		}catch(IllegalArgumentException invalid){
			showMessage(R.string.qq_group_publish_rejected);
			return;
		}
		submission=request;
		message=0;
		hideKeyboard();
		setReviewEditable(false);
		updateActions();
		// Keep the queued API request bound to the original credential, not a later session token.
		request.bindNBWSession(session).setNBWCancellationCleanup(()->finishSubmit(request, model, R.string.qq_group_publish_unconfirmed));
		request.setCallback(new Callback<>(){
			@Override public void onSuccess(QQGroupRequest.SubmissionResult result){ finishSubmit(request, model, 0); }
			@Override public void onError(ErrorResponse error){
				int status=error instanceof MastodonErrorResponse http ? http.httpStatus : 0;
				finishSubmit(request, model, switch(status){
					case 409 -> R.string.qq_group_publish_conflict;
					case 400, 422 -> R.string.qq_group_publish_rejected;
					default -> R.string.qq_group_publish_unconfirmed;
				});
			}
		}).exec(account);
	}

	private void finishSubmit(QQGroupRequest<?> request, Review model, int status){
		if(submission!=request) return;
		submission=null;
		setReviewEditable(true);
		if(review!=model || !model.grant.canRead() || !isCurrentPage()){
			syncAccess();
			return;
		}
		if(status!=0){ showMessage(status); return; }
		Toast.makeText(getActivity(), R.string.qq_group_publish_success, Toast.LENGTH_SHORT).show();
		Nav.finish(this);
	}

	private void setReviewEditable(boolean enabled){
		if(body==null || review==null) return;
		for(int i=0;i<body.getChildCount();i++){
			View child=body.getChildAt(i);
			child.setEnabled(enabled);
			if(child instanceof LinearLayout row){
				for(int j=0;j<row.getChildCount();j++)
					if(row.getChildAt(j) instanceof EditText field) field.setEnabled(enabled);
			}
		}
	}

	private void chooseProvince(Review model, TextView region){
		if(submission!=null || model!=review || grantForAction()==null || !model.grant.canRead()) return;
		List<QQGroupProvince.Province> provinces=QQGroupProvince.all();
		String[] labels=new String[provinces.size()];
		int checked=0;
		for(int i=0;i<provinces.size();i++){
			var province=provinces.get(i);
			labels[i]=province.name();
			if(province.code().equals(model.province)) checked=i;
		}
		provinceDialog=new AlertDialog.Builder(getActivity()).setTitle(R.string.qq_group_publish_province)
				.setSingleChoiceItems(labels, checked, (dialog, which)->{
					dialog.dismiss();
					if(submission!=null || review!=model || !isCurrentPage() || !model.grant.canRead()) return;
					model.province=provinces.get(which).code();
					region.setText(labels[which]);
					showMessage(0);
				}).show();
		provinceDialog.setOnDismissListener(dialog->{ if(provinceDialog==dialog) provinceDialog=null; });
	}

	/** A stable local Back action only while reviewing; the first step uses AppKit's normal pop. */
	public Runnable getReviewBackAction(){ return review==null || root==null ? null : reviewBackAction; }

	private void previousStep(){
		if(review==null || submission!=null || !isCurrentPage()) return;
		if(review.grant.canRead()) draft=review.link;
		review=null;
		message=0;
		dismissProvince();
		hideKeyboard();
		render();
	}

	private boolean sameIdentity(){
		if(access==null || credential==null || credential.isBlank()) return false;
		var accounts=AccountSessionManager.getInstance();
		return account.equals(accounts.getLastActiveAccountID()) && accounts.tryGetAccount(account)==session
				&& session.token==token && Objects.equals(credential, token.accessToken);
	}

	private boolean isCurrentPage(){
		Activity activity=getActivity();
		return root!=null && isResumed() && !isHidden() && !isRemoving() && activity!=null && !activity.isFinishing()
				&& !getFragmentManager().isStateSaved() && !AppSecurity.isLocked()
				&& (!(activity instanceof MainActivity main) || main.getTopmostFragment()==this);
	}

	private ContentAccessCoordinator.Owner grantForAction(){
		if(!isCurrentPage()) return null;
		if(sameIdentity()){
			var grant=access.capture();
			if(grant!=null && grant.canRead()) return grant;
		}
		syncAccess();
		return null;
	}

	private void syncAccess(){
		if(root==null) return;
		boolean same=sameIdentity();
		if(read!=null && (!same || !read.grant.canRead())) cancelRead();
		boolean rebuild=false;
		if(!same){
			rebuild=!draft.isEmpty() || type!=null;
			draft="";
			type=null;
			attempt=null;
		}
		if(review!=null && (!same || !review.grant.canRead())){
			cancelSubmit();
			review=null;
			rebuild=true;
		}
		if(rebuild){
			message=0;
			dismissProvince();
			hideKeyboard();
			render();
		}else updateActions();
	}

	private void cancelRead(){
		ReadTask previous=read;
		read=null;
		if(previous!=null) previous.cancel();
	}

	private void cancelSubmit(){
		var previous=submission;
		submission=null;
		if(previous!=null){
			previous.cancel();
			message=R.string.qq_group_publish_unconfirmed;
			setReviewEditable(true);
		}
	}

	private void dismissProvince(){
		if(provinceDialog!=null) provinceDialog.dismiss();
	}

	private void hideKeyboard(){
		if(root!=null){
			root.getContext().getSystemService(InputMethodManager.class).hideSoftInputFromWindow(root.getWindowToken(), 0);
			root.requestFocus();
		}
	}

	private void showMessage(int resource){ message=resource; updateActions(); }

	@Override public void onResume(){
		super.onResume();
		syncAccess();
	}

	@Override public void onPause(){
		cancelRead();
		cancelSubmit();
		dismissProvince();
		super.onPause();
	}

	@Override public void onHiddenChanged(boolean hidden){
		super.onHiddenChanged(hidden);
		if(hidden){ cancelRead(); cancelSubmit(); dismissProvince(); }
		else syncAccess();
	}

	@Override public void onDestroyView(){
		cancelRead();
		cancelSubmit();
		dismissProvince();
		if(accessSubscription!=null){ accessSubscription.cancel(); accessSubscription=null; }
		executor.shutdownNow();
		executor=null;
		root=body=footer=null;
		scroll=null;
		headerProgress=null;
		stepLabel=error=readHint=readIndicator=null;
		primary=previous=paste=null;
		clear=null;
		general=local=null;
		super.onDestroyView();
	}

	private final class TypeCard extends LinearLayout{
		private final String value;
		private final ImageView icon;
		private final RadioButton radio;

		TypeCard(Context context, String value, int graphic, int titleRes, int hintRes){
			super(context);
			this.value=value;
			setGravity(Gravity.CENTER_VERTICAL);
			setPadding(V.dp(12), V.dp(10), V.dp(12), V.dp(10));
			icon=icon(context, graphic, R.attr.colorM3OnSurfaceVariant);
			icon.setPadding(V.dp(7), V.dp(7), V.dp(7), V.dp(7));
			addView(icon, new LinearLayout.LayoutParams(V.dp(34), V.dp(34)));
			LinearLayout labels=column(context);
			labels.setPaddingRelative(V.dp(12), 0, V.dp(8), 0);
			TextView title=text(context, 15, R.attr.colorM3OnSurface, true);
			title.setText(titleRes);
			labels.addView(title);
			TextView hint=text(context, 13, R.attr.colorM3OnSurfaceVariant, false);
			hint.setText(hintRes);
			labels.addView(hint);
			labels.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
			addView(labels, new LinearLayout.LayoutParams(0, -2, 1));
			radio=new RadioButton(context);
			radio.setMinWidth(0);
			radio.setMinimumWidth(0);
			radio.setMinHeight(0);
			radio.setMinimumHeight(0);
			radio.setBackground(null);
			radio.setClickable(false);
			radio.setFocusable(false);
			radio.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
			addView(radio, new LinearLayout.LayoutParams(-2, -2));
			setContentDescription(context.getString(titleRes)+", "+context.getString(hintRes));
			setFocusable(true);
			setOnClickListener(v->{
				if(value.equals(type) || grantForAction()==null) return;
				type=value;
				cancelRead();
				showMessage(0);
			});
		}

		void update(){
			Context context=getContext();
			boolean selected=value.equals(type);
			int edge=selected ? R.attr.colorM3Primary : R.attr.colorM3OutlineVariant;
			setBackground(new RippleDrawable(ripple(context), outline(context,
					selected ? R.attr.colorM3PrimaryContainer : R.attr.colorM3Surface, 12, edge), null));
			icon.setBackground(outline(context, selected ? R.attr.colorM3Surface : R.attr.colorM3SurfaceVariant, 8, 0));
			icon.setColorFilter(color(context, selected ? R.attr.colorM3Primary : R.attr.colorM3OnSurfaceVariant));
			radio.setButtonTintList(ColorStateList.valueOf(color(context, selected ? R.attr.colorM3Primary : R.attr.colorM3Outline)));
			radio.setChecked(selected);
		}

		@Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info){
			super.onInitializeAccessibilityNodeInfo(info);
			info.setClassName(RadioButton.class.getName());
			info.setCheckable(true);
			info.setChecked(value.equals(type));
		}
	}

	private void addField(int title, View row, View field, int top){
		field.setId(View.generateViewId());
		addLabel(title, field, top);
		body.addView(row, gap(7));
	}

	private void addLabel(int title, View field, int top){
		TextView label=text(body.getContext(), 14, R.attr.colorM3OnSurface, true);
		label.setText(title);
		if(field!=null) label.setLabelFor(field.getId());
		body.addView(label, gap(top));
	}

	private static LinearLayout fieldRow(Context context){
		LinearLayout row=new LinearLayout(context);
		row.setGravity(Gravity.CENTER_VERTICAL);
		row.setPaddingRelative(V.dp(12), 0, 0, 0);
		row.setMinimumHeight(V.dp(48));
		row.setBackground(outline(context, R.attr.colorM3Surface, 12, R.attr.colorM3OutlineVariant));
		return row;
	}

	private static EditText edit(Context context, String value, int inputType){
		EditText field=new EditText(context);
		field.setTextSize(15);
		field.setInputType(inputType);
		field.setSingleLine(true);
		field.setTextColor(color(context, R.attr.colorM3OnSurface));
		field.setHintTextColor(color(context, R.attr.colorM3OnSurfaceVariant));
		field.setBackground(null);
		field.setPadding(V.dp(12), V.dp(11), V.dp(12), V.dp(11));
		field.setText(value);
		// Never let the framework save an invite or fetched metadata as view state.
		field.setSaveEnabled(false);
		return field;
	}

	private static void watch(EditText field, Consumer<String> changed){
		field.addTextChangedListener(new TextWatcher(){
			@Override public void beforeTextChanged(CharSequence s, int start, int count, int after){}
			@Override public void onTextChanged(CharSequence s, int start, int before, int count){}
			@Override public void afterTextChanged(Editable text){ changed.accept(text.toString()); }
		});
	}

	private static Button button(Context context, int color){
		Button button=new Button(context);
		button.setAllCaps(false);
		button.setMinWidth(0);
		button.setMinimumWidth(0);
		button.setMinHeight(V.dp(48));
		button.setTextSize(14);
		button.setTextColor(color(context, color));
		button.setPadding(V.dp(12), V.dp(5), V.dp(12), V.dp(5));
		return button;
	}

	private static ImageButton iconButton(Context context, int graphic, int color, int description){
		ImageButton image=new ImageButton(context);
		image.setImageDrawable(tinted(context, graphic, color));
		image.setBackground(selectable(context));
		image.setContentDescription(context.getString(description));
		return image;
	}

	private static ImageView icon(Context context, int graphic, int color){
		ImageView icon=new ImageView(context);
		icon.setImageResource(graphic);
		icon.setColorFilter(color(context, color));
		icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
		return icon;
	}

	private static Drawable tinted(Context context, int graphic, int color){
		Drawable icon=context.getDrawable(graphic).mutate();
		icon.setTint(color(context, color));
		return icon;
	}

	private static TextView text(Context context, int size, int color, boolean bold){
		TextView text=new TextView(context);
		text.setTextSize(size);
		text.setTextColor(color(context, color));
		if(bold) text.setTypeface(Typeface.DEFAULT_BOLD);
		return text;
	}

	private static LinearLayout column(Context context){
		LinearLayout layout=new LinearLayout(context);
		layout.setOrientation(LinearLayout.VERTICAL);
		return layout;
	}

	private static LinearLayout.LayoutParams gap(int top){
		LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(-1, -2);
		params.topMargin=V.dp(top);
		return params;
	}

	private static int color(Context context, int attr){ return UiUtils.getThemeColor(context, attr); }

	private static GradientDrawable outline(Context context, int fill, int radius, int stroke){
		GradientDrawable shape=new GradientDrawable();
		shape.setColor(color(context, fill));
		shape.setCornerRadius(V.dp(radius));
		if(stroke!=0) shape.setStroke(V.dp(1), color(context, stroke));
		return shape;
	}

	private static ColorStateList ripple(Context context){
		return ColorStateList.valueOf(ColorUtils.setAlphaComponent(color(context, R.attr.colorM3OnSurface), 28));
	}

	private static RippleDrawable selectable(Context context){
		return new RippleDrawable(ripple(context), null, outline(context, R.attr.colorM3Surface, 12, 0));
	}
}
