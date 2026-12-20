package org.joinmastodon.android.ui.map;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.drawable.RippleDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;

import me.grishka.appkit.utils.V;

import org.joinmastodon.android.R;
import org.joinmastodon.android.model.map.MapModels;
import org.joinmastodon.android.sponsors.SponsorUi;
import org.joinmastodon.android.ui.utils.UiUtils;
import org.joinmastodon.android.ui.views.CircularAvatarImageView;

/** Single scrolling surface, including the variable-height notice and actions at position 0. */
final class MapPeopleAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder>{
	// Snapshot display fields, not DTO references: in-place anonymization must also cause a diff.
	record Row(String id,boolean anonymous,String account,String name,String avatar,String precision){
		static Row of(MapModels.Point point){
			MapModels.Account account=point.anonymous ? null : point.account;
			String name=account==null ? null : account.displayName;
			if(account!=null && (name==null || name.isBlank())) name=account.username;
			return new Row(point.id,point.anonymous,account==null ? null : account.id,name,
					account==null ? null : account.avatar,point.precisionLevel);
		}
		boolean sameAvatar(Row other){
			return other!=null && id.equals(other.id) && anonymous==other.anonymous
					&& Objects.equals(account,other.account) && Objects.equals(avatar,other.avatar);
		}
	}
	private final RecyclerView list;
	private final LinearLayoutManager manager;
	private final Consumer<LinearLayout> renderHeader;
	private final Function<String,MapModels.Point> resolve;
	private final Function<String,String> precisionLabel;
	private final Consumer<MapModels.Point> focus,profile;
	private final MapAvatarRenderer images;
	private final Set<PersonHolder> bound=new HashSet<>();
	private LinearLayout header;
	private boolean members;
	private List<Row> rows=List.of();

	MapPeopleAdapter(RecyclerView list,MapAvatarRenderer images,Consumer<LinearLayout> renderHeader,
			Function<String,MapModels.Point> resolve,Function<String,String> precisionLabel,
			Consumer<MapModels.Point> focus,Consumer<MapModels.Point> profile){
		this.list=list; this.images=images; this.renderHeader=renderHeader;
		this.resolve=resolve; this.precisionLabel=precisionLabel; this.focus=focus; this.profile=profile;
		manager=new LinearLayoutManager(list.getContext());
		manager.setItemPrefetchEnabled(false);
		list.setLayoutManager(manager); list.setItemAnimator(null); list.setItemViewCacheSize(0);
		list.setClipToPadding(false); list.setPadding(0,V.dp(4),0,V.dp(20));
		list.setSaveEnabled(false); list.setAdapter(this);
	}

	@Override public int getItemCount(){ return 1+rows.size(); }
	@Override public int getItemViewType(int position){ return position==0 ? 0 : 1; }
	@Override public RecyclerView.ViewHolder onCreateViewHolder(ViewGroup parent,int type){
		LinearLayout layout=new LinearLayout(parent.getContext()); layout.setOrientation(LinearLayout.VERTICAL);
		layout.setLayoutParams(new RecyclerView.LayoutParams(-1,-2));
		return type==0 ? new RecyclerView.ViewHolder(layout){} : new PersonHolder(layout);
	}
	@Override public void onBindViewHolder(RecyclerView.ViewHolder holder,int position){
		if(holder instanceof PersonHolder person){
			bound.add(person); person.bind(rows.get(position-1));
		}else{
			header=(LinearLayout)holder.itemView;
			header.removeAllViews(); renderHeader.accept(header);
		}
	}
	@Override public void onViewRecycled(RecyclerView.ViewHolder holder){
		if(holder instanceof PersonHolder person){ bound.remove(person); person.release(); }
		else{
			((LinearLayout)holder.itemView).removeAllViews();
			if(header==holder.itemView) header=null;
		}
	}

	void clearHeader(){ if(header!=null) header.removeAllViews(); }
	void updateHeader(){ notifyItemChanged(0); }
	void top(){ manager.scrollToPositionWithOffset(0,0); }
	void releaseImages(){
		for(PersonHolder holder:bound) holder.dropImage();
		list.getRecycledViewPool().clear();
	}
	void restoreImages(){
		for(PersonHolder holder:bound) if(holder.row!=null && !holder.hasImage) holder.bind(holder.row);
	}
	void clear(){ clear(false); }
	void clear(boolean members){
		this.members=members;
		list.stopScroll(); clearHeader(); header=null;
		for(PersonHolder holder:bound) holder.release();
		bound.clear(); rows=List.of();
		// Discard attached, cached and pooled holders now, not after another animation frame.
		list.setAdapter(null); list.getRecycledViewPool().clear(); list.setAdapter(this); top();
	}

	/** Synchronous revocation, with no async differ holding an old identity or rebinding it later. */
	boolean submit(Collection<MapModels.Point> people,Set<String> cluster){
		List<Row> next=new ArrayList<>(cluster.isEmpty() ? people.size() : cluster.size());
		for(MapModels.Point point:people) if(cluster.isEmpty() || cluster.contains(point.id)) next.add(Row.of(point));
		List<Row> old=rows;
		if(next.equals(old)) return false;
		Map<String,Integer> positions=new HashMap<>();
		for(int i=0;i<next.size();i++) positions.put(next.get(i).id,i);
		for(PersonHolder holder:bound){
			if(holder.row==null) continue;
			Integer index=positions.get(holder.row.id);
			if(index==null) holder.release();
			else if(!holder.row.equals(next.get(index))) holder.bind(next.get(index));
		}
		int first=manager.findFirstVisibleItemPosition();
		View anchor=first>0 && first<=old.size() ? manager.findViewByPosition(first) : null;
		Integer target=anchor==null ? null : positions.get(old.get(first-1).id);
		int offset=anchor==null ? 0 : manager.getDecoratedTop(anchor)-list.getPaddingTop();
		rows=next;
		if(old.isEmpty()) notifyItemRangeInserted(1,next.size());
		else if(next.isEmpty()) notifyItemRangeRemoved(1,old.size());
		else if(old.size()+next.size()<=512){
			// Only bounded lists use Myers; a distant jump between two large cities must stay O(n).
			DiffUtil.calculateDiff(new DiffUtil.Callback(){
				@Override public int getOldListSize(){ return 1+old.size(); }
				@Override public int getNewListSize(){ return 1+next.size(); }
				@Override public boolean areItemsTheSame(int a,int b){
					return a==0 || b==0 ? a==b : old.get(a-1).id.equals(next.get(b-1).id);
				}
				@Override public boolean areContentsTheSame(int a,int b){ return a==0 || old.get(a-1).equals(next.get(b-1)); }
			},false).dispatchUpdatesTo(this);
		}else dispatchLinear(old,next,positions);
		if(target!=null && target+1!=first) manager.scrollToPositionWithOffset(target+1,offset);
		return true;
	}

	/** Preserve the in-order subsequence and relay contiguous remove/insert/change ranges. */
	private void dispatchLinear(List<Row> old,List<Row> next,Map<String,Integer> positions){
		int a=0,b=0;
		while(a<old.size()){
			int start=a;
			Integer to=null;
			while(a<old.size()){
				to=positions.get(old.get(a).id);
				if(to!=null && to>=b) break;
				a++;
			}
			if(a>start) notifyItemRangeRemoved(1+b,a-start);
			if(a==old.size()) break;
			if(to>b) notifyItemRangeInserted(1+b,to-b);
			b=to;
			if(!old.get(a).equals(next.get(b))) notifyItemChanged(1+b);
			a++; b++;
		}
		if(b<next.size()) notifyItemRangeInserted(1+b,next.size()-b);
	}

	private final class PersonHolder extends RecyclerView.ViewHolder{
		private final ImageView avatar;
		private final TextView title,hint;
		private final Button profileButton;
		private Row row;
		private boolean hasImage;
		PersonHolder(LinearLayout layout){
			super(layout);
			Context context=layout.getContext();
			int primary=UiUtils.getThemeColor(context,R.attr.colorM3Primary);
			LinearLayout line=new LinearLayout(context); line.setGravity(Gravity.CENTER_VERTICAL);
			line.setMinimumHeight(V.dp(76)); line.setPadding(0,V.dp(8),0,V.dp(8));
			layout.addView(line,new LinearLayout.LayoutParams(-1,-2));
			avatar=new CircularAvatarImageView(context); avatar.setScaleType(ImageView.ScaleType.CENTER_CROP);
			avatar.setBackgroundColor((primary&0x00ffffff)|0x1f000000); avatar.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
			LinearLayout.LayoutParams av=new LinearLayout.LayoutParams(V.dp(48),V.dp(48)); av.setMarginEnd(V.dp(12)); line.addView(avatar,av);
			LinearLayout details=new LinearLayout(context); details.setOrientation(LinearLayout.VERTICAL);
			title=new TextView(context); title.setTextAppearance(R.style.m3_title_medium);
			title.setTextColor(UiUtils.getThemeColor(context,R.attr.colorM3OnSurface));
			title.setSingleLine(); title.setEllipsize(TextUtils.TruncateAt.END); details.addView(title);
			hint=new TextView(context); hint.setTextAppearance(R.style.m3_body_small);
			hint.setTextColor(UiUtils.getThemeColor(context,R.attr.colorM3OnSurfaceVariant));
			hint.setPadding(0,V.dp(4),0,0); details.addView(hint);
			line.addView(details,new LinearLayout.LayoutParams(0,-2,1));
			profileButton=SponsorUi.inlineAction(line,context.getString(R.string.map_ui_view_profile),()->activate(true));
			profileButton.setMinHeight(V.dp(48)); profileButton.getLayoutParams().height=-2;
			profileButton.setMaxWidth(Math.max(V.dp(96),context.getResources().getDisplayMetrics().widthPixels/3));
			profileButton.setSingleLine(false); profileButton.setTextColor(primary);
			profileButton.setBackground(new RippleDrawable(ColorStateList.valueOf((primary&0x00ffffff)|0x24000000),
					SponsorUi.rounded((primary&0x00ffffff)|0x17000000,20),SponsorUi.rounded(0xffffffff,20)));
			layout.setBackground(new RippleDrawable(ColorStateList.valueOf((primary&0x00ffffff)|0x24000000),null,SponsorUi.rounded(0xffffffff,12)));
			layout.setOnClickListener(v->activate(false));
			View divider=new View(context); divider.setBackgroundColor((UiUtils.getThemeColor(context,R.attr.colorM3OutlineVariant)&0x00ffffff)|0x80000000);
			layout.addView(divider,new LinearLayout.LayoutParams(-1,Math.max(1,V.dp(.5f))));
		}
		private void activate(boolean openProfile){
			int position=getBindingAdapterPosition();
			if(row==null || position<=0 || position>rows.size() || !row.equals(rows.get(position-1))) return;
			MapModels.Point point=resolve.apply(row.id);
			if(point==null || !row.equals(Row.of(point))) return;
			if(!openProfile) focus.accept(point);
			else if(!row.anonymous && row.account!=null && !row.account.isBlank()) profile.accept(point);
		}
		void bind(Row value){
			MapModels.Point point=resolve.apply(value.id);
			if(point==null){ release(); return; }
			Context context=itemView.getContext();
			if(list.getVisibility()!=View.VISIBLE) dropImage();
			else if(!hasImage || !value.sameAvatar(row)){
				images.bind(avatar,point,Math.min(256,V.dp(48))); hasImage=true;
			}
			row=value;
			String name=value.name==null || value.name.isBlank() ? context.getString(R.string.map_ui_anonymous_person) : value.name;
			title.setText(name); hint.setText(value.anonymous ? context.getString(R.string.map_ui_anonymous_summary) : precisionLabel.apply(value.precision));
			itemView.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);
			itemView.setContentDescription(context.getString(members ? R.string.map_render_details : R.string.map_render_focus,name)+". "+hint.getText());
			boolean identified=!value.anonymous && value.account!=null && !value.account.isBlank();
			profileButton.setVisibility(identified ? View.VISIBLE : View.GONE);
			profileButton.setContentDescription(identified ? context.getString(R.string.map_render_profile,name) : null);
		}
		void dropImage(){ images.unbind(avatar); hasImage=false; }
		void release(){
			row=null; dropImage(); title.setText(null); hint.setText(null);
			itemView.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
			itemView.setContentDescription(null); profileButton.setContentDescription(null); profileButton.setVisibility(View.GONE);
		}
	}
}
