package org.joinmastodon.android.fragments.qqgroups;

import android.app.Fragment;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.SpannableString;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.text.style.ImageSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import org.joinmastodon.android.R;
import org.joinmastodon.android.api.requests.qqgroups.QQGroupProvince;
import org.joinmastodon.android.api.requests.qqgroups.QQGroupRequest;
import org.joinmastodon.android.api.session.AccountSession;
import org.joinmastodon.android.api.session.AccountSessionManager;
import org.joinmastodon.android.api.session.ContentAccessCoordinator;
import org.joinmastodon.android.qqgroups.QQGroupRetirements;
import org.joinmastodon.android.ui.OutlineProviders;
import org.joinmastodon.android.ui.utils.QQGroupAvatarImageDownloader;
import org.joinmastodon.android.ui.utils.UiUtils;
import org.joinmastodon.android.ui.views.FlowLayout;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import me.grishka.appkit.Nav;
import me.grishka.appkit.api.Callback;
import me.grishka.appkit.api.ErrorResponse;
import me.grishka.appkit.imageloader.ViewImageLoader;
import me.grishka.appkit.imageloader.requests.ImageLoaderRequest;
import me.grishka.appkit.utils.V;
import me.grishka.appkit.views.BottomSheet;

/** Approved QQ groups. The search and applied filter combination own the list cursor. */
public class QQGroupDirectoryFragment extends Fragment{
	private static final int MATCH=ViewGroup.LayoutParams.MATCH_PARENT, WRAP=ViewGroup.LayoutParams.WRAP_CONTENT;
	private static final int PAGE_SIZE=25;
	private static final long DEBOUNCE_MS=300;
	private final Handler handler=new Handler(Looper.getMainLooper());
	private final Set<String> seenCursors=new HashSet<>(), visibleIds=new HashSet<>(), retiredIds=new HashSet<>();
	private String account, query="", cursor;
	private Filters filters=Filters.NONE;
	private AccountSession session;
	private ContentAccessCoordinator.Owner identity;
	private ContentAccessCoordinator.Cancelable accessSubscription;
	private Runnable retirementSubscription;
	private boolean ownerRetired, controlsEnabled, loading, loaded, pageFailed;
	private int generation, total;
	private QQGroupRequest<QQGroupRequest.Page> request;
	private final Runnable searchDebounce=()->load(true);
	private FilterSheet filterSheet;

	private RecyclerView list;
	private Adapter adapter;
	private ProgressBar progress;
	private TextView resultHeading, resultCount, empty, endLabel;
	private Button publish, typeChip, regionChip, memberChip, clearFilters, retry;
	private EditText search;
	private ImageButton clearSearch;

	private record Filters(String type, String province, String members){
		static final Filters NONE=new Filters(null, null, null);
		boolean active(){ return type!=null || province!=null || members!=null; }
	}

	@Override public void onCreate(Bundle state){
		super.onCreate(state);
		account=getArguments()==null ? null : getArguments().getString("account");
		session=account==null ? null : AccountSessionManager.getInstance().tryGetAccount(account);
		if(QQGroupRequest.isSupported(session)) identity=session.getContentAccessCoordinator().capture();
	}

	@Override public View onCreateView(LayoutInflater inflater, @Nullable ViewGroup container, Bundle state){
		Context context=inflater.getContext();
		int background=color(context, R.attr.colorM3Background), text=color(context, R.attr.colorM3OnSurface);
		int muted=color(context, R.attr.colorM3OnSurfaceVariant), primary=color(context, R.attr.colorM3Primary);
		FrameLayout root=new FrameLayout(context);
		root.setBackgroundColor(background);
		LinearLayout screen=column(context);
		screen.setFocusableInTouchMode(true);
		root.addView(screen, new FrameLayout.LayoutParams(MATCH, MATCH));

		LinearLayout backRow=new LinearLayout(context);
		backRow.setGravity(Gravity.CENTER_VERTICAL);
		backRow.setPaddingRelative(V.dp(12), 0, V.dp(12), 0);
		ImageButton back=iconButton(context, R.drawable.ic_novel_chevron_left, text, 17, 18, R.string.qq_group_detail_back);
		back.setOnClickListener(v->Nav.finish(this));
		backRow.addView(back, new LinearLayout.LayoutParams(V.dp(36), V.dp(36)));
		screen.addView(backRow, new LinearLayout.LayoutParams(MATCH, V.dp(46)));

		LinearLayout content=column(context);
		content.setPaddingRelative(V.dp(17), V.dp(12), V.dp(17), V.dp(16));
		screen.addView(content, new LinearLayout.LayoutParams(MATCH, 0, 1));
		LinearLayout titleRow=new LinearLayout(context);
		titleRow.setGravity(Gravity.CENTER_VERTICAL);
		TextView title=text(context, 24, text, 600);
		title.setText(R.string.qq_group_directory_title);
		ViewCompat.setAccessibilityHeading(title, true);
		LinearLayout.LayoutParams titleParams=new LinearLayout.LayoutParams(0, WRAP, 1);
		titleParams.setMarginEnd(V.dp(8));
		titleRow.addView(title, titleParams);
		publish=button(context, 11.5f, color(context, R.attr.colorM3OnPrimary), 600);
		publish.setPaddingRelative(V.dp(11), 0, V.dp(11), 0);
		publish.setBackground(ripple(primary, 16, Color.TRANSPARENT, publish.getCurrentTextColor()));
		setIconText(publish, getString(R.string.qq_group_publish), R.drawable.ic_novel_plus, 14, true);
		publish.setOnClickListener(v->openPublish());
		titleRow.addView(publish, new LinearLayout.LayoutParams(WRAP, V.dp(32)));
		content.addView(titleRow, new LinearLayout.LayoutParams(MATCH, V.dp(36)));
		TextView subtitle=text(context, 13, muted, 400);
		subtitle.setText(R.string.qq_group_directory_subtitle);
		content.addView(subtitle, marginTop(MATCH, WRAP, 5));

		LinearLayout searchRow=new LinearLayout(context);
		searchRow.setGravity(Gravity.CENTER_VERTICAL);
		searchRow.setPaddingRelative(V.dp(12), 0, V.dp(4), 0);
		searchRow.setBackground(rounded(tint(context, R.attr.colorM3Surface, R.attr.colorM3OnSurface, 0.04f), 10,
				color(context, R.attr.colorM3OutlineVariant)));
		ImageView searchIcon=image(context, R.drawable.ic_novel_search, muted, 15);
		searchRow.addView(searchIcon, new LinearLayout.LayoutParams(V.dp(15), V.dp(15)));
		search=new EditText(context);
		search.setSingleLine(true);
		search.setTextSize(12.5f);
		search.setGravity(Gravity.CENTER_VERTICAL);
		search.setPaddingRelative(V.dp(8), 0, V.dp(6), 0);
		search.setBackground(null);
		search.setTextColor(text);
		search.setHintTextColor(muted);
		search.setHint(R.string.qq_group_search);
		search.setImeOptions(EditorInfo.IME_ACTION_SEARCH | EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
		search.setText(query);
		searchRow.addView(search, new LinearLayout.LayoutParams(0, MATCH, 1));
		clearSearch=iconButton(context, R.drawable.ic_close_20px, muted, 16, 16, R.string.qq_group_directory_clear_search);
		clearSearch.setOnClickListener(v->{ if(ensureUsable()) search.setText(""); });
		searchRow.addView(clearSearch, new LinearLayout.LayoutParams(V.dp(36), MATCH));
		clearSearch.setVisibility(query.isEmpty() ? View.GONE : View.VISIBLE);
		content.addView(searchRow, marginTop(MATCH, V.dp(43), 18));
		search.addTextChangedListener(new TextWatcher(){
			@Override public void beforeTextChanged(CharSequence s, int start, int count, int after){}
			@Override public void onTextChanged(CharSequence s, int start, int before, int count){}
			@Override public void afterTextChanged(Editable value){
				String next=value.toString().trim();
				clearSearch.setVisibility(value.length()==0 ? View.GONE : View.VISIBLE);
				if(!ensureUsable() || next.equals(query)) return;
				query=next;
				resetList();
				if(filterSheet!=null) filterSheet.refreshPreview();
				handler.postDelayed(searchDebounce, DEBOUNCE_MS);
			}
		});
		search.setOnEditorActionListener((view, action, event)->{
			if(action!=EditorInfo.IME_ACTION_SEARCH) return false;
			hideSearchKeyboard();
			handler.removeCallbacks(searchDebounce);
			if(!loaded) load(true);
			return true;
		});

		LinearLayout shortcuts=new LinearLayout(context);
		typeChip=shortcut(context);
		regionChip=shortcut(context);
		memberChip=shortcut(context);
		for(Button chip:List.of(typeChip, regionChip, memberChip)){
			LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(0, V.dp(33), 1);
			if(chip!=memberChip) params.setMarginEnd(V.dp(7));
			shortcuts.addView(chip, params);
		}
		content.addView(shortcuts, marginTop(MATCH, WRAP, 11));

		LinearLayout heading=new LinearLayout(context);
		heading.setGravity(Gravity.CENTER_VERTICAL);
		resultHeading=text(context, 13.5f, text, 600);
		resultHeading.setSingleLine(true);
		resultHeading.setEllipsize(TextUtils.TruncateAt.END);
		ViewCompat.setAccessibilityHeading(resultHeading, true);
		heading.addView(resultHeading, new LinearLayout.LayoutParams(0, WRAP, 1));
		resultCount=text(context, 11, muted, 400);
		heading.addView(resultCount);
		clearFilters=button(context, 11.5f, primary, 600);
		clearFilters.setText(R.string.qq_group_filter_clear);
		clearFilters.setBackground(ripple(Color.TRANSPARENT, 8, Color.TRANSPARENT, primary));
		clearFilters.setOnClickListener(v->applyFilters(Filters.NONE));
		LinearLayout.LayoutParams clearParams=new LinearLayout.LayoutParams(WRAP, V.dp(24));
		clearParams.setMarginStart(V.dp(9));
		heading.addView(clearFilters, clearParams);
		content.addView(heading, marginTop(MATCH, V.dp(24), 15));

		FrameLayout results=new FrameLayout(context);
		content.addView(results, marginTop(MATCH, 0, 5, 1));
		list=new RecyclerView(context);
		list.setLayoutManager(new LinearLayoutManager(context));
		list.setItemAnimator(null);
		adapter=new Adapter(context);
		list.setAdapter(adapter);
		addRowDividers(context);
		results.addView(list, new FrameLayout.LayoutParams(MATCH, MATCH));
		list.addOnScrollListener(new RecyclerView.OnScrollListener(){
			@Override public void onScrolled(@NonNull RecyclerView recyclerView, int dx, int dy){
				if(cursor==null || loading || pageFailed || adapter==null) return;
				LinearLayoutManager manager=(LinearLayoutManager)recyclerView.getLayoutManager();
				if(manager!=null && manager.findLastVisibleItemPosition()>=adapter.getItemCount()-3){
					int current=generation;
					handler.post(()->{ if(current==generation && !pageFailed) load(false); });
				}
			}
		});
		empty=text(context, 13, muted, 400);
		empty.setGravity(Gravity.CENTER);
		empty.setVisibility(View.GONE);
		results.addView(empty, new FrameLayout.LayoutParams(MATCH, WRAP, Gravity.CENTER));
		progress=new ProgressBar(context);
		progress.setVisibility(View.GONE);
		results.addView(progress, new FrameLayout.LayoutParams(V.dp(32), V.dp(32), Gravity.CENTER));
		retry=button(context, 13, muted, 500);
		retry.setBackground(ripple(Color.TRANSPARENT, 8, Color.TRANSPARENT, primary));
		retry.setVisibility(View.GONE);
		retry.setOnClickListener(v->load(!loaded));
		content.addView(retry, new LinearLayout.LayoutParams(MATCH, V.dp(36)));
		endLabel=text(context, 10.5f, muted, 400);
		endLabel.setText(R.string.qq_group_end_of_list);
		endLabel.setGravity(Gravity.CENTER);
		endLabel.setVisibility(View.GONE);
		content.addView(endLabel, new LinearLayout.LayoutParams(MATCH, V.dp(20)));

		updateHeadings();
		setControlsEnabled(false);
		ViewCompat.setOnApplyWindowInsetsListener(root, (view, insets)->{
			Insets bars=insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
			Insets ime=insets.getInsets(WindowInsetsCompat.Type.ime());
			view.setPadding(bars.left, bars.top, bars.right, Math.max(bars.bottom, ime.bottom));
			return insets;
		});
		ViewCompat.requestApplyInsets(root);
		return root;
	}

	@Override public void onViewCreated(View view, Bundle savedInstanceState){
		super.onViewCreated(view, savedInstanceState);
		retirementSubscription=QQGroupRetirements.observe(id->{
			if(view!=getView() || !ensureUsable()) return;
			// Invalidate both request generations, including a page started before the typed 410.
			reload();
			if(filterSheet!=null) filterSheet.refreshPreview();
		});
		if(identity!=null){
			accessSubscription=session.getContentAccessCoordinator().observe(ignored->{
				if(view==getView()) updateAccess();
				// AccountSessionManager emits deactivation just before replacing the selected account.
				handler.post(()->{ if(view==getView()) updateAccess(); });
			});
		}
		updateAccess();
	}

	@Override public void onResume(){
		super.onResume();
		updateAccess();
	}

	@Override public void onPause(){
		closeFilterSheet();
		super.onPause();
	}

	private boolean canUse(){
		return adapter!=null && isAdded() && !ownerRetired && identity!=null && identity.sameIdentity() && identity.canDispatch();
	}

	private boolean ensureUsable(){
		if(canUse()) return true;
		updateAccess();
		return false;
	}

	private void updateAccess(){
		if(adapter==null) return;
		if(identity==null || !identity.sameIdentity()) ownerRetired=true;
		if(!canUse()){
			if(controlsEnabled || !query.isEmpty() || filters.active()){
				setControlsEnabled(false);
				closeFilterSheet();
				hideSearchKeyboard();
				query="";
				filters=Filters.NONE;
				resetList();
				search.setText("");
			}
			empty.setText(ownerRetired ? R.string.qq_group_account_unavailable : R.string.content_access_required_title);
			empty.setVisibility(View.VISIBLE);
		}else if(!controlsEnabled){
			setControlsEnabled(true);
			reload();
		}
	}

	private void setControlsEnabled(boolean enabled){
		controlsEnabled=enabled;
		for(View control:List.of(publish, typeChip, regionChip, memberChip, clearFilters, search, clearSearch)){
			control.setEnabled(enabled);
			control.setAlpha(enabled ? 1f : 0.55f);
		}
	}

	private void resetList(){
		cancelList();
		cursor=null;
		seenCursors.clear();
		visibleIds.clear();
		retiredIds.clear();
		loaded=pageFailed=false;
		total=0;
		adapter.groups.clear();
		adapter.notifyDataSetChanged();
		list.scrollToPosition(0);
		progress.setVisibility(View.GONE);
		empty.setVisibility(View.GONE);
		retry.setVisibility(View.GONE);
		endLabel.setVisibility(View.GONE);
		list.setVisibility(View.INVISIBLE);
		updateHeadings();
	}

	private void cancelList(){
		generation++;
		handler.removeCallbacks(searchDebounce);
		var old=request;
		request=null;
		loading=false;
		if(old!=null) old.cancel();
	}

	private void reload(){
		resetList();
		load(true);
	}

	private void load(boolean first){
		if(!ensureUsable() || loading || !first && cursor==null) return;
		loading=true;
		pageFailed=false;
		progress.setVisibility(adapter.groups.isEmpty() ? View.VISIBLE : View.GONE);
		empty.setVisibility(View.GONE);
		retry.setVisibility(View.GONE);
		int token=++generation;
		var next=QQGroupRequest.list(query, filters.type(), filters.province(), filters.members(), cursor, PAGE_SIZE);
		request=next;
		next.bindNBWSession(session).setNBWCancellationCleanup(()->failPage(token, first)).setCallback(new Callback<>(){
			@Override public void onSuccess(QQGroupRequest.Page page){
				if(token!=generation || !ensureUsable()) return;
				loading=false;
				loaded=true;
				request=null;
				int start=adapter.groups.size();
				for(QQGroupRequest.Group group:page.items){
					if(QQGroupRetirements.isRemoved(group.id)) retiredIds.add(group.id);
					else if(visibleIds.add(group.id)) adapter.groups.add(group);
				}
				cursor=!TextUtils.isEmpty(page.next_cursor) && seenCursors.add(page.next_cursor) ? page.next_cursor : null;
				total=Math.max(adapter.groups.size(), page.total-retiredIds.size());
				int inserted=adapter.groups.size()-start;
				if(inserted>0) adapter.notifyItemRangeInserted(start, inserted);
				list.invalidate();
				list.setVisibility(adapter.groups.isEmpty() ? View.INVISIBLE : View.VISIBLE);
				updateResultState();
				// A page may contain only known retired or duplicate results. Do not strand its cursor.
				if(cursor!=null && adapter.groups.size()==start) handler.post(()->{ if(token==generation) load(false); });
			}
			@Override public void onError(ErrorResponse error){ failPage(token, first); }
		}).exec(account);
	}

	private void failPage(int token, boolean first){
		if(token!=generation || !ensureUsable()) return;
		loading=false;
		request=null;
		pageFailed=true;
		progress.setVisibility(View.GONE);
		retry.setText(first ? R.string.qq_group_directory_failed : R.string.qq_group_page_failed);
		retry.setVisibility(View.VISIBLE);
	}

	private void updateResultState(){
		boolean noRows=adapter.groups.isEmpty(), end=cursor==null;
		progress.setVisibility(noRows && !end ? View.VISIBLE : View.GONE);
		empty.setText(filters.active() || !query.isEmpty() ? R.string.qq_group_no_results : R.string.qq_group_empty);
		empty.setVisibility(noRows && end ? View.VISIBLE : View.GONE);
		endLabel.setVisibility(end && !noRows && !filters.active() && query.isEmpty() ? View.VISIBLE : View.GONE);
		updateHeadings();
	}

	private void updateHeadings(){
		Context context=resultHeading.getContext();
		resultHeading.setText(filters.active() ? R.string.qq_group_filtered_results : query.isEmpty() ? R.string.qq_group_all_groups : R.string.qq_group_search_results);
		resultCount.setText(loaded ? getResources().getQuantityString(R.plurals.qq_group_result_count, total, total) : "");
		clearFilters.setVisibility(filters.active() ? View.VISIBLE : View.GONE);
		setShortcut(typeChip, filters.type()==null ? getString(R.string.qq_group_filter_type) : getString(typeLabel(filters.type())), filters.type()!=null);
		setShortcut(regionChip, filters.province()==null ? getString(R.string.qq_group_filter_region) : QQGroupProvince.name(filters.province()), filters.province()!=null);
		setShortcut(memberChip, filters.members()==null ? getString(R.string.qq_group_filter_members) : getString(memberLabel(filters.members())), filters.members()!=null);
	}

	private void hideSearchKeyboard(){
		if(search==null) return;
		var imm=search.getContext().getSystemService(InputMethodManager.class);
		if(imm!=null) imm.hideSoftInputFromWindow(search.getWindowToken(), 0);
		search.clearFocus();
	}

	private void openFilterSheet(){
		if(!ensureUsable() || filterSheet!=null) return;
		hideSearchKeyboard();
		FilterSheet sheet=new FilterSheet(getActivity(), filters);
		filterSheet=sheet;
		sheet.setOnDismissListener(dialog->{
			sheet.cancelPreview();
			if(filterSheet==sheet) filterSheet=null;
		});
		sheet.show();
		sheet.refreshPreview();
	}

	private void closeFilterSheet(){
		FilterSheet sheet=filterSheet;
		filterSheet=null;
		if(sheet==null) return;
		sheet.cancelPreview();
		sheet.dismiss();
	}

	private void applyFilters(Filters next){
		if(!ensureUsable()) return;
		if(!next.equals(filters)){
			filters=next;
			reload();
		}else if(!loaded && !loading) reload();
	}

	private void openPublish(){
		if(!ensureUsable()) return;
		hideSearchKeyboard();
		Bundle args=new Bundle();
		args.putString("account", account);
		Nav.go(getActivity(), QQGroupPublishFragment.class, args);
	}

	private final class FilterSheet extends BottomSheet{
		private final List<Runnable> updateChips=new ArrayList<>();
		private final Button apply;
		private final FlowLayout otherRegions;
		private Filters draft;
		private QQGroupRequest<QQGroupRequest.Page> preview;
		private final Runnable previewDebounce=this::loadPreview;
		private int previewGeneration;

		FilterSheet(Context context, Filters applied){
			super(context);
			draft=applied;
			int surface=color(context, R.attr.colorM3Surface), onSurface=color(context, R.attr.colorM3OnSurface);
			int primary=color(context, R.attr.colorM3Primary), onPrimary=color(context, R.attr.colorM3OnPrimary);
			FrameLayout sheet=new FrameLayout(context);
			GradientDrawable bg=rounded(surface, 20, Color.TRANSPARENT);
			int r=V.dp(20);
			bg.setCornerRadii(new float[]{r,r,r,r,0,0,0,0});
			sheet.setBackground(bg);
			LinearLayout panel=column(context);
			panel.setPaddingRelative(V.dp(17), V.dp(9), V.dp(17), V.dp(16));
			int height=Math.max(200, Math.min(396, context.getResources().getConfiguration().screenHeightDp-48));
			sheet.addView(panel, new FrameLayout.LayoutParams(MATCH, V.dp(height)));
			View handle=new View(context);
			handle.setBackground(rounded(color(context, R.attr.colorM3OutlineVariant), 2, Color.TRANSPARENT));
			LinearLayout.LayoutParams handleParams=new LinearLayout.LayoutParams(V.dp(30), V.dp(4));
			handleParams.gravity=Gravity.CENTER_HORIZONTAL;
			panel.addView(handle, handleParams);

			LinearLayout header=new LinearLayout(context);
			header.setGravity(Gravity.CENTER_VERTICAL);
			TextView title=text(context, 18, onSurface, 600);
			title.setText(R.string.qq_group_filter_title);
			ViewCompat.setAccessibilityHeading(title, true);
			header.addView(title, new LinearLayout.LayoutParams(0, WRAP, 1));
			Button reset=button(context, 11.5f, primary, 600);
			reset.setPaddingRelative(V.dp(2), 0, V.dp(2), 0);
			reset.setBackground(ripple(Color.TRANSPARENT, 6, Color.TRANSPARENT, primary));
			reset.setText(R.string.qq_group_filter_reset);
			reset.setOnClickListener(v->changeDraft(Filters.NONE));
			header.addView(reset, new LinearLayout.LayoutParams(WRAP, V.dp(24)));
			panel.addView(header, marginTop(MATCH, WRAP, 13));

			ScrollView scroll=new ScrollView(context);
			scroll.setVerticalScrollBarEnabled(false);
			panel.addView(scroll, marginTop(MATCH, 0, 13, 1));
			LinearLayout options=column(context);
			scroll.addView(options, new ScrollView.LayoutParams(MATCH, WRAP));

			section(options, R.string.qq_group_filter_type, 0);
			LinearLayout types=optionRow(options, 6);
			for(String type:new String[]{null, QQGroupRequest.GENERAL, QQGroupRequest.LOCAL})
				option(types, getString(typeLabel(type)), 0, type);

			section(options, R.string.qq_group_filter_region, 13);
			LinearLayout regions=optionRow(options, 6);
			option(regions, getString(R.string.qq_group_filter_any_region), 1, null);
			option(regions, QQGroupProvince.name(QQGroupProvince.BEIJING), 1, QQGroupProvince.BEIJING);
			option(regions, QQGroupProvince.name(QQGroupProvince.SHANGHAI), 1, QQGroupProvince.SHANGHAI);
			ImageButton expand=iconButton(context, R.drawable.ic_novel_chevron_down, primary, 16, 8, R.string.qq_group_directory_more_regions);
			regions.addView(expand, new LinearLayout.LayoutParams(V.dp(28), V.dp(28)));
			otherRegions=new FlowLayout(context);
			options.addView(otherRegions, marginTop(MATCH, WRAP, 6));
			for(QQGroupProvince.Province region:QQGroupProvince.all()){
				if(isFeaturedRegion(region.code())) continue;
				FrameLayout slot=new FrameLayout(context);
				slot.setPaddingRelative(0, 0, V.dp(7), V.dp(6));
				otherRegions.addView(slot, new ViewGroup.LayoutParams(WRAP, WRAP));
				option(slot, region.name(), 1, region.code());
			}
			setRegionsExpanded(expand, applied.province()!=null && !isFeaturedRegion(applied.province()));
			expand.setOnClickListener(v->setRegionsExpanded(expand, otherRegions.getVisibility()!=View.VISIBLE));

			section(options, R.string.qq_group_filter_members, 13);
			LinearLayout members=optionRow(options, 6);
			option(members, getString(R.string.qq_group_filter_any_members), 2, null);
			option(members, getString(R.string.qq_group_filter_under_100), 2, QQGroupRequest.UNDER_100);
			members=optionRow(options, 6);
			option(members, getString(R.string.qq_group_filter_100_to_199), 2, QQGroupRequest.FROM_100_TO_199);
			option(members, getString(R.string.qq_group_filter_200_plus), 2, QQGroupRequest.AT_LEAST_200);

			apply=button(context, 13, onPrimary, 600);
			apply.setText(R.string.qq_group_filter_apply);
			apply.setBackground(ripple(primary, 21, Color.TRANSPARENT, onPrimary));
			apply.setOnClickListener(v->{
				if(!ensureUsable()) return;
				closeFilterSheet();
				applyFilters(draft);
			});
			panel.addView(apply, marginTop(MATCH, V.dp(42), 13));
			setContentView(sheet);
			setNavigationBarBackground(new ColorDrawable(surface), !UiUtils.isDarkTheme());
		}

		private void section(LinearLayout options, int label, int top){
			Context context=options.getContext();
			TextView section=text(context, 12.5f, color(context, R.attr.colorM3OnSurface), 600);
			section.setText(label);
			ViewCompat.setAccessibilityHeading(section, true);
			options.addView(section, marginTop(MATCH, WRAP, top));
		}

		private LinearLayout optionRow(LinearLayout options, int top){
			LinearLayout row=new LinearLayout(options.getContext());
			row.setGravity(Gravity.CENTER_VERTICAL);
			options.addView(row, marginTop(MATCH, WRAP, top));
			return row;
		}

		private void option(ViewGroup parent, String label, int section, String value){
			Context context=parent.getContext();
			Button chip=button(context, 11.5f, color(context, R.attr.colorM3OnSurfaceVariant), 500);
			chip.setPaddingRelative(V.dp(9), 0, V.dp(9), 0);
			if(parent instanceof LinearLayout){
				LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(WRAP, V.dp(28));
				params.setMarginEnd(V.dp(7));
				parent.addView(chip, params);
			}else parent.addView(chip, new FrameLayout.LayoutParams(WRAP, V.dp(28)));
			Runnable update=()->{
				String current=switch(section){ case 0 -> draft.type(); case 1 -> draft.province(); default -> draft.members(); };
				boolean selected=Objects.equals(current, value);
				int text=color(context, selected ? R.attr.colorM3Primary : R.attr.colorM3OnSurfaceVariant);
				int stroke=selected ? text : tint(context, R.attr.colorM3Surface, R.attr.colorM3OutlineVariant, 0.45f);
				int fill=tint(context, R.attr.colorM3Surface, selected ? R.attr.colorM3Primary : R.attr.colorM3OnSurface, selected ? 0.10f : 0.04f);
				chip.setSelected(selected);
				chip.setTextColor(text);
				chip.setTypeface(typeface(selected ? 600 : 500));
				chip.setBackground(ripple(fill, 8, stroke, text));
				setIconText(chip, label, selected ? R.drawable.ic_novel_check : 0, 11, true);
			};
			updateChips.add(update);
			update.run();
			chip.setOnClickListener(v->changeDraft(switch(section){
				case 0 -> new Filters(value, draft.province(), draft.members());
				case 1 -> new Filters(draft.type(), value, draft.members());
				default -> new Filters(draft.type(), draft.province(), value);
			}));
		}

		private void setRegionsExpanded(ImageButton expand, boolean enabled){
			otherRegions.setVisibility(enabled ? View.VISIBLE : View.GONE);
			expand.setRotation(enabled ? 180 : 0);
			expand.setContentDescription(getString(enabled ? R.string.qq_group_directory_fewer_regions : R.string.qq_group_directory_more_regions));
		}

		private void changeDraft(Filters next){
			if(!ensureUsable() || draft.equals(next)) return;
			draft=next;
			updateChips.forEach(Runnable::run);
			refreshPreview();
		}

		private void refreshPreview(){
			cancelPreview();
			apply.setText(R.string.qq_group_filter_apply);
			if(filterSheet==this && canUse()) handler.postDelayed(previewDebounce, DEBOUNCE_MS);
		}

		private void loadPreview(){
			if(filterSheet!=this || dismissed || !isShowing() || !ensureUsable()) return;
			int token=++previewGeneration;
			String keyword=query;
			var next=QQGroupRequest.list(keyword, draft.type(), draft.province(), draft.members(), null, 1);
			preview=next;
			next.bindNBWSession(session).setNBWCancellationCleanup(()->finishPreview(token, keyword, null)).setCallback(new Callback<>(){
				@Override public void onSuccess(QQGroupRequest.Page page){
					finishPreview(token, keyword, page.items.stream().anyMatch(group->QQGroupRetirements.isRemoved(group.id)) ? null : page.total);
				}
				@Override public void onError(ErrorResponse error){ finishPreview(token, keyword, null); }
			}).exec(account);
		}

		private void finishPreview(int token, String keyword, Integer count){
			if(filterSheet!=this || dismissed || token!=previewGeneration || !keyword.equals(query) || !ensureUsable()) return;
			preview=null;
			if(count!=null) apply.setText(getResources().getQuantityString(R.plurals.qq_group_filter_apply_count, count, count));
		}

		private void cancelPreview(){
			previewGeneration++;
			handler.removeCallbacks(previewDebounce);
			var old=preview;
			preview=null;
			if(old!=null) old.cancel();
		}
	}

	private static boolean isFeaturedRegion(String code){
		return QQGroupProvince.BEIJING.equals(code) || QQGroupProvince.SHANGHAI.equals(code);
	}

	private static int typeLabel(String type){
		if(type==null) return R.string.qq_group_filter_any_type;
		return QQGroupRequest.GENERAL.equals(type) ? R.string.qq_group_type_general : R.string.qq_group_type_local;
	}

	private static int memberLabel(String members){
		return switch(members){
			case QQGroupRequest.UNDER_100 -> R.string.qq_group_filter_under_100;
			case QQGroupRequest.FROM_100_TO_199 -> R.string.qq_group_filter_100_to_199;
			default -> R.string.qq_group_filter_200_plus;
		};
	}

	private Button shortcut(Context context){
		Button button=button(context, 11.5f, color(context, R.attr.colorM3OnSurfaceVariant), 500);
		button.setPaddingRelative(V.dp(2), 0, V.dp(2), 0);
		button.setAutoSizeTextTypeUniformWithConfiguration(9, 12, 1, TypedValue.COMPLEX_UNIT_SP);
		button.setOnClickListener(v->openFilterSheet());
		return button;
	}

	private void setShortcut(Button button, String label, boolean active){
		Context context=button.getContext();
		int ink=color(context, active ? R.attr.colorM3Primary : R.attr.colorM3OnSurfaceVariant);
		int fill=active ? tint(context, R.attr.colorM3Background, R.attr.colorM3Primary, 0.10f) : color(context, R.attr.colorM3Background);
		int stroke=color(context, R.attr.colorM3OutlineVariant);
		if(active) stroke=UiUtils.alphaBlendColors(stroke, ink, 0.25f);
		button.setSelected(active);
		button.setTextColor(ink);
		button.setTypeface(typeface(active ? 600 : 500));
		button.setBackground(ripple(fill, 8, stroke, ink));
		setIconText(button, label, R.drawable.ic_novel_chevron_down, 12, false);
	}

	private void addRowDividers(Context context){
		Paint paint=new Paint();
		paint.setColor(color(context, R.attr.colorM3OutlineVariant));
		list.addItemDecoration(new RecyclerView.ItemDecoration(){
			@Override public void onDrawOver(@NonNull Canvas canvas, @NonNull RecyclerView parent, @NonNull RecyclerView.State state){
				for(int i=0;i<parent.getChildCount();i++){
					View child=parent.getChildAt(i);
					int position=parent.getChildAdapterPosition(child);
					if(position<0 || position>=state.getItemCount()-1) continue;
					canvas.drawRect(child.getLeft(), child.getBottom()-V.dp(1), child.getRight(), child.getBottom(), paint);
				}
			}
		});
	}

	private final class Adapter extends RecyclerView.Adapter<Holder>{
		final Context context;
		final List<QQGroupRequest.Group> groups=new ArrayList<>();
		Adapter(Context context){ this.context=context; }

		@NonNull @Override public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType){
			int text=color(context, R.attr.colorM3OnSurface), muted=color(context, R.attr.colorM3OnSurfaceVariant);
			LinearLayout row=new LinearLayout(context);
			row.setLayoutParams(new RecyclerView.LayoutParams(MATCH, V.dp(71)));
			row.setGravity(Gravity.CENTER_VERTICAL);
			row.setBackground(ripple(Color.TRANSPARENT, 8, Color.TRANSPARENT, text));
			FrameLayout avatarBox=new FrameLayout(context);
			avatarBox.setBackgroundColor(color(context, R.attr.colorM3SurfaceVariant));
			avatarBox.setOutlineProvider(OutlineProviders.roundedRect(11));
			avatarBox.setClipToOutline(true);
			ImageView placeholder=image(context, R.drawable.ic_group_24px, muted, 24);
			avatarBox.addView(placeholder, new FrameLayout.LayoutParams(V.dp(24), V.dp(24), Gravity.CENTER));
			ImageView avatar=new ImageView(context);
			avatar.setScaleType(ImageView.ScaleType.CENTER_CROP);
			avatarBox.addView(avatar, new FrameLayout.LayoutParams(MATCH, MATCH));
			row.addView(avatarBox, new LinearLayout.LayoutParams(V.dp(42), V.dp(42)));

			LinearLayout texts=column(context);
			LinearLayout.LayoutParams textParams=new LinearLayout.LayoutParams(0, WRAP, 1);
			textParams.setMarginStart(V.dp(10));
			textParams.setMarginEnd(V.dp(8));
			row.addView(texts, textParams);
			TextView name=text(context, 13.5f, text, 600);
			name.setSingleLine(true);
			name.setEllipsize(TextUtils.TruncateAt.END);
			texts.addView(name, new LinearLayout.LayoutParams(MATCH, WRAP));
			TextView meta=text(context, 11, muted, 400);
			meta.setSingleLine(true);
			meta.setEllipsize(TextUtils.TruncateAt.END);
			texts.addView(meta, marginTop(MATCH, WRAP, 4));
			TextView badge=text(context, 10, muted, 500);
			badge.setGravity(Gravity.CENTER);
			badge.setPaddingRelative(V.dp(6), 0, V.dp(6), 0);
			row.addView(badge, new LinearLayout.LayoutParams(WRAP, V.dp(21)));
			ImageView arrow=image(context, R.drawable.ic_novel_chevron_right, muted, 14);
			LinearLayout.LayoutParams arrowParams=new LinearLayout.LayoutParams(V.dp(14), V.dp(14));
			arrowParams.setMarginStart(V.dp(10));
			row.addView(arrow, arrowParams);
			return new Holder(row, avatar, name, meta, badge);
		}

		@Override public void onBindViewHolder(@NonNull Holder holder, int position){
			QQGroupRequest.Group group=groups.get(position);
			holder.bound=group;
			holder.name.setText(group.name);
			String number=QQGroupRequest.isGroupNumber(group.group_number) ? getString(R.string.qq_group_number_display, group.group_number) : "";
			if(group.member_count!=null && group.member_count>=0){
				String members=getResources().getQuantityString(R.plurals.qq_group_member_count, group.member_count, group.member_count);
				String lead=number.isEmpty() ? "" : number+"  │  ";
				SpannableString meta=new SpannableString(lead+"\uFFFC "+members);
				meta.setSpan(new ImageSpan(icon(context, R.drawable.ic_group_20px, holder.meta.getCurrentTextColor(), 12)), lead.length(), lead.length()+1, 0);
				holder.meta.setText(meta);
				holder.meta.setContentDescription(lead+members);
			}else{
				holder.meta.setText(number);
				holder.meta.setContentDescription(null);
			}
			boolean local=QQGroupRequest.LOCAL.equals(group.type);
			String region=local ? QQGroupProvince.name(group.province) : null;
			int tint=color(context, local ? R.attr.colorM3Primary : R.attr.colorM3OnSurfaceVariant);
			holder.badge.setTextColor(tint);
			holder.badge.setText(region==null ? getString(local ? R.string.qq_group_type_local : R.string.qq_group_type_general) : region);
			holder.badge.setBackground(rounded(tint(context, R.attr.colorM3Background, local ? R.attr.colorM3Primary : R.attr.colorM3OnSurface, local ? 0.10f : 0.06f), 6, Color.TRANSPARENT));
			holder.avatar.setImageDrawable(null);
			ImageLoaderRequest image=canUse() && !QQGroupRetirements.isRemoved(group.id)
					? QQGroupAvatarImageDownloader.request(account, group.group_number, group.avatar_url, V.dp(42)) : null;
			if(image!=null) ViewImageLoader.load(new ViewImageLoader.Target(){
				@Override public View getView(){ return holder.avatar; }
				@Override public void setImageDrawable(Drawable drawable){
					if(holder.bound==group && canUse() && !QQGroupRetirements.isRemoved(group.id) && QQGroupAvatarImageDownloader.accepts(image))
						holder.avatar.setImageDrawable(drawable);
				}
			}, null, image, false);
			holder.itemView.setOnClickListener(v->{
				if(holder.bound!=group || !ensureUsable() || QQGroupRetirements.isRemoved(group.id)) return;
				hideSearchKeyboard();
				Bundle args=new Bundle();
				args.putString("account", account);
				args.putString("groupID", group.id);
				Nav.go(getActivity(), QQGroupDetailFragment.class, args);
			});
		}

		@Override public void onViewRecycled(@NonNull Holder holder){
			holder.bound=null;
			holder.avatar.setImageDrawable(null);
			holder.itemView.setOnClickListener(null);
		}

		@Override public int getItemCount(){ return groups.size(); }
	}

	private static final class Holder extends RecyclerView.ViewHolder{
		final ImageView avatar;
		final TextView name, meta, badge;
		QQGroupRequest.Group bound;
		Holder(View row, ImageView avatar, TextView name, TextView meta, TextView badge){
			super(row);
			this.avatar=avatar;
			this.name=name;
			this.meta=meta;
			this.badge=badge;
		}
	}

	private static LinearLayout column(Context context){
		LinearLayout column=new LinearLayout(context);
		column.setOrientation(LinearLayout.VERTICAL);
		return column;
	}

	private static LinearLayout.LayoutParams marginTop(int width, int height, int top){ return marginTop(width, height, top, 0); }

	private static LinearLayout.LayoutParams marginTop(int width, int height, int top, float weight){
		LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(width, height, weight);
		params.topMargin=V.dp(top);
		return params;
	}

	private static TextView text(Context context, float size, int color, int weight){
		TextView text=new TextView(context);
		text.setTextSize(size);
		text.setTextColor(color);
		text.setIncludeFontPadding(false);
		text.setTypeface(typeface(weight));
		return text;
	}

	private static Button button(Context context, float size, int color, int weight){
		Button button=new Button(context);
		button.setAllCaps(false);
		button.setTextSize(size);
		button.setTextColor(color);
		button.setSingleLine(true);
		button.setEllipsize(TextUtils.TruncateAt.END);
		button.setIncludeFontPadding(false);
		button.setTypeface(typeface(weight));
		button.setLetterSpacing(0);
		button.setGravity(Gravity.CENTER);
		button.setMinWidth(0);
		button.setMinimumWidth(0);
		button.setMinHeight(0);
		button.setMinimumHeight(0);
		button.setPadding(0, 0, 0, 0);
		button.setStateListAnimator(null);
		button.setBackgroundTintList(null);
		return button;
	}

	private static Typeface typeface(int weight){
		if(Build.VERSION.SDK_INT>=28) return Typeface.create(Typeface.DEFAULT, weight, false);
		return weight>=600 ? Typeface.DEFAULT_BOLD : weight==500 ? Typeface.create("sans-serif-medium", Typeface.NORMAL) : Typeface.DEFAULT;
	}

	private static ImageButton iconButton(Context context, int res, int ink, int size, int radius, int description){
		ImageButton button=new ImageButton(context);
		button.setStateListAnimator(null);
		button.setBackgroundTintList(null);
		button.setBackground(ripple(Color.TRANSPARENT, radius, Color.TRANSPARENT, ink));
		button.setImageDrawable(icon(context, res, ink, size));
		button.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
		int inset=V.dp(((radius==8 ? 28 : 36)-size)/2f);
		button.setPadding(inset, inset, inset, inset);
		button.setContentDescription(context.getString(description));
		return button;
	}

	private static ImageView image(Context context, int res, int tint, int size){
		ImageView view=new ImageView(context);
		view.setImageDrawable(icon(context, res, tint, size));
		view.setScaleType(ImageView.ScaleType.FIT_CENTER);
		view.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
		return view;
	}

	private static Drawable icon(Context context, int resource, int tint, int size){
		Drawable icon=context.getDrawable(resource).mutate();
		icon.setTint(tint);
		icon.setBounds(0, 0, V.dp(size), V.dp(size));
		return icon;
	}

	private static void setIconText(TextView view, String label, int icon, int size, boolean start){
		view.setContentDescription(label);
		if(icon==0){ view.setText(label); return; }
		SpannableString text=new SpannableString(start ? "\uFFFC "+label : label+" \uFFFC");
		int offset=start ? 0 : text.length()-1;
		text.setSpan(new ImageSpan(icon(view.getContext(), icon, view.getCurrentTextColor(), size)), offset, offset+1, 0);
		view.setText(text);
	}

	private static int color(Context context, int attr){ return UiUtils.getThemeColor(context, attr); }
	private static int tint(Context context, int base, int tone, float amount){ return UiUtils.alphaBlendThemeColors(context, base, tone, amount); }

	private static GradientDrawable rounded(int fill, int radius, int stroke){
		GradientDrawable drawable=new GradientDrawable();
		drawable.setColor(fill);
		drawable.setCornerRadius(V.dp(radius));
		if(stroke!=Color.TRANSPARENT) drawable.setStroke(V.dp(1), stroke);
		return drawable;
	}

	private static Drawable ripple(int fill, int radius, int stroke, int ink){
		return new RippleDrawable(ColorStateList.valueOf((ink & 0x00FFFFFF) | 0x1F000000), rounded(fill, radius, stroke), rounded(Color.WHITE, radius, Color.TRANSPARENT));
	}

	@Override public void onDestroyView(){
		if(retirementSubscription!=null){ retirementSubscription.run(); retirementSubscription=null; }
		if(accessSubscription!=null){ accessSubscription.cancel(); accessSubscription=null; }
		closeFilterSheet();
		cancelList();
		list.setAdapter(null);
		adapter=null;
		list=null;
		progress=null;
		resultHeading=resultCount=empty=endLabel=null;
		publish=typeChip=regionChip=memberChip=clearFilters=retry=null;
		search=null;
		clearSearch=null;
		controlsEnabled=false;
		super.onDestroyView();
	}
}
