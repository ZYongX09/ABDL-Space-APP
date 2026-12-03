package org.joinmastodon.android.ui.displayitems;

import android.app.Activity;
import android.content.Context;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.LayerDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;

import org.joinmastodon.android.R;
import org.joinmastodon.android.model.Attachment;
import org.joinmastodon.android.model.Status;
import org.joinmastodon.android.ui.OutlineProviders;
import org.joinmastodon.android.ui.PhotoLayoutHelper;
import org.joinmastodon.android.ui.drawables.SpoilerStripesDrawable;
import org.joinmastodon.android.ui.photoviewer.AltTextSheet;
import org.joinmastodon.android.ui.utils.MediaAttachmentViewController;
import org.joinmastodon.android.ui.utils.NBWImageRequests;
import org.joinmastodon.android.ui.views.FrameLayoutThatOnlyMeasuresFirstChild;
import org.joinmastodon.android.ui.views.MaxWidthFrameLayout;
import org.joinmastodon.android.ui.views.MediaGridLayout;
import org.joinmastodon.android.utils.TypedObjectPool;

import java.util.ArrayList;
import java.util.List;

import me.grishka.appkit.imageloader.ImageLoaderViewHolder;
import me.grishka.appkit.imageloader.requests.ImageLoaderRequest;
import me.grishka.appkit.imageloader.requests.UrlImageLoaderRequest;
import me.grishka.appkit.utils.V;

public class MediaGridStatusDisplayItem extends StatusDisplayItem{
	private static final String TAG="MediaGridDisplayItem";

	private final PhotoLayoutHelper.TiledLayoutResult tiledLayout;
	private final TypedObjectPool<GridItemType, MediaAttachmentViewController> viewPool;
	private final List<Attachment> attachments;
	private static final int ROW_SIDE_PADDING=16; // dp
	private static final int[] IMAGE_SIZE_BUCKETS={64, 96, 128, 160, 192, 256, 320, 400, 512, 640, 768}; // dp
	private final String[] imageUrls;
	private UrlImageLoaderRequest[] sizedRequests, standaloneRequests;
	private int requestGridWidth;
	private int requestDensity;
	public final Status status;
	public boolean sensitiveRevealed;
	public String sensitiveTitle;

	public MediaGridStatusDisplayItem(String parentID, Callbacks callbacks, Context context, PhotoLayoutHelper.TiledLayoutResult tiledLayout, List<Attachment> attachments, Status status){
		super(parentID, callbacks, context);
		this.tiledLayout=tiledLayout;
		this.viewPool=callbacks.getAttachmentViewsPool();
		this.attachments=attachments;
		this.status=status;
		sensitiveRevealed=!status.sensitive;
		imageUrls=new String[attachments.size()];
		for(int i=0;i<imageUrls.length;i++){
			Attachment att=attachments.get(i);
			imageUrls[i]=MediaGridImageUrl.select(att.type, att.url, att.previewUrl);
		}
	}

	@Override
	public Type getType(){
		return Type.MEDIA_GRID;
	}

	@Override
	public int getImageCount(){
		return imageUrls.length;
	}

	@Override
	public ImageLoaderRequest getImageRequest(int index){
		// Standalone StatusView has no list geometry when it binds its children.
		if(standaloneRequests==null){
			standaloneRequests=new UrlImageLoaderRequest[imageUrls.length];
			for(int i=0;i<standaloneRequests.length;i++) standaloneRequests[i]=createRequest(i,V.dp(500),V.dp(500));
		}
		return NBWImageRequests.current(standaloneRequests[index]);
	}

	/** Row width is in pixels, after RecyclerView padding and item decoration. */
	public ImageLoaderRequest getImageRequest(int index, int rowWidth){
		int gridWidth=rowWidth-rowStartPadding(fullWidth)-V.dp(ROW_SIDE_PADDING);
		if(gridWidth<=0)
			return null;
		int density=context.getResources().getDisplayMetrics().densityDpi;
		if(sizedRequests==null || gridWidth!=requestGridWidth || density!=requestDensity){
			var measurement=new MediaGridLayout.Measurement();
			measurement.update(tiledLayout, gridWidth);
			sizedRequests=new UrlImageLoaderRequest[imageUrls.length];
			for(int i=0;i<imageUrls.length;i++){
				var tile=tiledLayout.tiles[i];
				int width=measurement.tileWidth(tile), height=measurement.tileHeight(tile);
				if(width>0 && height>0)
					sizedRequests[i]=createRequest(i, sizeBucket(width), sizeBucket(height));
			}
			requestGridWidth=gridWidth;
			requestDensity=density;
		}
		return NBWImageRequests.current(sizedRequests[index]);
	}

	private UrlImageLoaderRequest createRequest(int index, int width, int height){
		String url=imageUrls[index];
		return TextUtils.isEmpty(url) ? null : new UrlImageLoaderRequest(url, width, height);
	}

	private static int rowStartPadding(boolean fullWidth){
		return V.dp(fullWidth ? ROW_SIDE_PADDING : 64);
	}

	private static int sizeBucket(int size){
		for(int bucket:IMAGE_SIZE_BUCKETS){
			int pixels=V.dp(bucket);
			if(size<=pixels)
				return pixels;
		}
		return V.dp(IMAGE_SIZE_BUCKETS[IMAGE_SIZE_BUCKETS.length-1]);
	}

	public enum GridItemType{
		PHOTO,
		VIDEO,
		GIFV
	}

	public static class Holder extends StatusDisplayItem.Holder<MediaGridStatusDisplayItem> implements ImageLoaderViewHolder{
		private final FrameLayout wrapper;
		private final MediaGridLayout layout;
		private final View.OnClickListener clickListener=this::onViewClick, altTextClickListener=this::onAltTextClick;
		private final ArrayList<MediaAttachmentViewController> controllers=new ArrayList<>();

		private final MaxWidthFrameLayout overlays;

		private final View sensitiveOverlay;
		private final LayerDrawable sensitiveOverlayBG;
		private static final ColorDrawable drawableForWhenThereIsNoBlurhash=new ColorDrawable(0xffffffff);
		private final TextView hideSensitiveButton;
		private final TextView sensitiveText;
		private boolean thereAreFailedImages;
		private boolean automaticRetryRequested;

		public Holder(Activity activity, ViewGroup parent){
			super(new FrameLayoutThatOnlyMeasuresFirstChild(activity));
			wrapper=(FrameLayout)itemView;
			layout=new MediaGridLayout(activity);
			wrapper.addView(layout);
			wrapper.setClipToPadding(false);

			overlays=new MaxWidthFrameLayout(activity);
			overlays.setMaxWidth(V.dp(MediaGridLayout.MAX_WIDTH));
			wrapper.addView(overlays, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER_HORIZONTAL));

			hideSensitiveButton=(TextView) activity.getLayoutInflater().inflate(R.layout.alt_text_badge, overlays, false);
			hideSensitiveButton.setText(R.string.hide);
			FrameLayout.LayoutParams lp;
			overlays.addView(hideSensitiveButton, lp=new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, V.dp(24), Gravity.END | Gravity.BOTTOM));
			int margin=V.dp(8);
			lp.setMargins(margin, margin, margin, margin);

			activity.getLayoutInflater().inflate(R.layout.overlay_image_sensitive, overlays);
			sensitiveOverlay=findViewById(R.id.sensitive_overlay);
			sensitiveOverlayBG=(LayerDrawable) sensitiveOverlay.getBackground().mutate();
			sensitiveOverlayBG.setDrawableByLayerId(R.id.left_drawable, new SpoilerStripesDrawable(false));
			sensitiveOverlayBG.setDrawableByLayerId(R.id.right_drawable, new SpoilerStripesDrawable(true));
			sensitiveOverlay.setBackground(sensitiveOverlayBG);
			sensitiveOverlay.setOnClickListener(v->revealSensitive());
			sensitiveOverlay.setOutlineProvider(OutlineProviders.roundedRect(8));
			sensitiveOverlay.setClipToOutline(true);
			hideSensitiveButton.setOnClickListener(v->hideSensitive());

			sensitiveText=findViewById(R.id.sensitive_text);
		}

		@Override
		public void onBind(MediaGridStatusDisplayItem item){
			thereAreFailedImages=false;
			automaticRetryRequested=false;
			wrapper.setPaddingRelative(rowStartPadding(item.fullWidth), 0, V.dp(ROW_SIDE_PADDING), V.dp(8));

			layout.setTiledLayout(item.tiledLayout);
			for(MediaAttachmentViewController c:controllers){
				item.viewPool.reuse(c.type, c);
			}
			layout.removeAllViews();
			controllers.clear();
			int i=0;
			for(Attachment att:item.attachments){
				MediaAttachmentViewController c=item.viewPool.obtain(switch(att.type){
					case IMAGE -> GridItemType.PHOTO;
					case VIDEO -> GridItemType.VIDEO;
					case GIFV -> GridItemType.GIFV;
					default -> throw new IllegalStateException("Unexpected value: "+att.type);
				});
				if(c.view.getLayoutParams()==null)
					c.view.setLayoutParams(new MediaGridLayout.LayoutParams(item.tiledLayout.tiles[i]));
				else
					((MediaGridLayout.LayoutParams) c.view.getLayoutParams()).tile=item.tiledLayout.tiles[i];
				layout.addView(c.view);
				c.view.setOnClickListener(clickListener);
				c.view.setTag(i);
				if(c.altButton!=null){
					c.altButton.setOnClickListener(altTextClickListener);
					c.altButton.setTag(i);
					c.altButton.setAlpha(1f);
				}
				controllers.add(c);

				c.bind(org.joinmastodon.android.translation.PostTranslationSupport.displayedAttachment(item.status, att), item.status);
				i++;
			}

			if(!item.sensitiveRevealed){
				sensitiveOverlay.setVisibility(View.VISIBLE);
				layout.setVisibility(View.INVISIBLE);
				updateBlurhashInSensitiveOverlay();
			}else{
				sensitiveOverlay.setVisibility(View.GONE);
				layout.setVisibility(View.VISIBLE);
			}
			hideSensitiveButton.setVisibility(item.status.sensitive ? View.VISIBLE : View.GONE);
			if(!TextUtils.isEmpty(item.sensitiveTitle))
				sensitiveText.setText(item.sensitiveTitle);
			else
				sensitiveText.setText(R.string.sensitive_content_explain);
		}

		@Override
		public void setImage(int index, Drawable drawable){
			if(index<controllers.size())
				controllers.get(index).setImage(drawable);
		}

		@Override
		public void clearImage(int index){
			if(index<controllers.size())
				controllers.get(index).clearImage();
		}

		@Override
		public void onImageLoadingFailed(int index, Throwable error){
			if(index<controllers.size()){
				controllers.get(index).showFailedOverlay();
				thereAreFailedImages=true;
				if(!automaticRetryRequested){
					automaticRetryRequested=true;
					item.callbacks.scheduleRetryFailedImages();
				}
			}
		}

		private void onViewClick(View v){
			int index=(Integer)v.getTag();
			item.callbacks.openPhotoViewer(item.parentID, item.status, index, this);
			if(thereAreFailedImages){
				for(MediaAttachmentViewController controller:controllers){
					if(controller.isFailedOverlayShown()){
						controller.clearImage();
					}
				}
				item.callbacks.retryFailedImages();
			}
		}

		private void onAltTextClick(View v){
			int index=(Integer)v.getTag();
			Attachment att=item.attachments.get(index);
			new AltTextSheet(v.getContext(), org.joinmastodon.android.translation.PostTranslationSupport.displayedAttachment(item.status, att)).show();
		}

		public MediaAttachmentViewController getViewController(int index){
			return controllers.get(index);
		}

		public void setClipChildren(boolean clip){
			layout.setClipChildren(clip);
			wrapper.setClipChildren(clip);
		}

		private void updateBlurhashInSensitiveOverlay(){
			Drawable d=item.attachments.get(0).blurhashPlaceholder;
			sensitiveOverlayBG.setDrawableByLayerId(R.id.blurhash, d==null ? drawableForWhenThereIsNoBlurhash : d.mutate());
		}

		private void revealSensitive(){
			if(item.sensitiveRevealed)
				return;
			item.sensitiveRevealed=true;
			V.setVisibilityAnimated(sensitiveOverlay, View.GONE);
			layout.setVisibility(View.VISIBLE);
		}

		private void hideSensitive(){
			if(!item.sensitiveRevealed)
				return;
			updateBlurhashInSensitiveOverlay();
			item.sensitiveRevealed=false;
			V.setVisibilityAnimated(sensitiveOverlay, View.VISIBLE, ()->layout.setVisibility(View.INVISIBLE));
		}

		public MediaGridLayout getLayout(){
			return layout;
		}

		public View getSensitiveOverlay(){
			return sensitiveOverlay;
		}
	}
}
