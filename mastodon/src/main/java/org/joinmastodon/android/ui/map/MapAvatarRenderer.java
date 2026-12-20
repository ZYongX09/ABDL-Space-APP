package org.joinmastodon.android.ui.map;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.widget.ImageView;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Consumer;

import me.grishka.appkit.imageloader.ImageCache;
import me.grishka.appkit.imageloader.ImageLoaderCallback;
import me.grishka.appkit.imageloader.requests.ImageLoaderRequest;
import me.grishka.appkit.imageloader.requests.UrlImageLoaderRequest;

import org.joinmastodon.android.R;
import org.joinmastodon.android.model.map.MapModels;
import org.joinmastodon.android.ui.utils.NBWImageRequests;

/** One ticket per live marker or bound view. ImageCache owns its source drawable. */
class MapAvatarRenderer{
	private final Context context;
	private final Handler main=new Handler(Looper.getMainLooper());
	private final Map<Object,Ticket> pending=new HashMap<>();
	private static final class Ticket{
		ImageCache.PendingImageRequest request;
		volatile boolean cancelled;
	}
	record Key(String initial,String url,String accountId){}

	static Key key(MapModels.Point point){
		MapModels.Account account=point.anonymous ? null : point.account;
		if(account==null) return new Key("?",null,null);
		String name=account.displayName;
		if(name==null || name.isBlank()) name=account.username;
		String initial=name==null || name.isBlank() ? "?" : name.substring(0,name.offsetByCodePoints(0,1));
		String url=account.avatar;
		return new Key(initial,url!=null && url.startsWith("https://") ? url : null,account.id);
	}

	MapAvatarRenderer(Context context){ this.context=context.getApplicationContext(); }
	boolean requiresSoftwareCopy(Bitmap bitmap){ return bitmap.getConfig()==Bitmap.Config.HARDWARE; }
	Bitmap copyForSoftwareCanvas(Bitmap bitmap){ return bitmap.copy(Bitmap.Config.ARGB_8888,false); }

	void render(MapModels.Point point,Consumer<Bitmap> callback){
		render(point.id,key(point),true,callback,()->{});
	}

	void render(String id,Key key,boolean placeholder,Consumer<Bitmap> callback,Runnable failed){
		cancel(id); // Must precede the synchronous placeholder and *every* early return.
		if(placeholder) callback.accept(draw(null,key.initial));
		if(key.url==null) return;
		load(id,key.url,96,drawable->{
			Bitmap bitmap;
			try{ bitmap=draw(drawable,key.initial); }
			catch(RuntimeException error){ failed.run(); return; }
			callback.accept(bitmap);
		},failed);
	}

	void bind(ImageView image,MapModels.Point point,int size){
		cancel(image);
		image.setImageResource(point.anonymous ? R.drawable.ic_person_24px : R.drawable.image_placeholder);
		String url=key(point).url;
		if(url!=null) load(image,url,size,image::setImageDrawable,()->{});
	}

	void unbind(ImageView image){
		cancel(image); image.setImageDrawable(null);
	}

	ImageCache.PendingImageRequest request(ImageLoaderRequest request,ImageLoaderCallback callback){
		return ImageCache.getInstance(context).get(request,null,callback,true);
	}

	private void load(Object owner,String url,int size,Consumer<Drawable> loaded,Runnable failed){
		Ticket ticket=new Ticket(); pending.put(owner,ticket);
		try{
			ImageLoaderRequest scoped=NBWImageRequests.current(new UrlImageLoaderRequest(url,size,size));
			if(scoped==null){ cancel(owner); failed.run(); return; }
			ticket.request=request(scoped,new ImageLoaderCallback(){
				@Override public void onImageLoaded(ImageLoaderRequest request,Drawable drawable){ deliver(request,drawable); }
				@Override public void onImageLoadingFailed(ImageLoaderRequest request,Throwable error){ deliver(request,null); }
				private void deliver(ImageLoaderRequest request,Drawable drawable){
					if(ticket.cancelled) return;
					main.postAtTime(()->{
						if(pending.get(owner)!=ticket) return;
						pending.remove(owner); ticket.cancelled=true;
						if(drawable!=null && NBWImageRequests.accepts(scoped) && NBWImageRequests.accepts(request)) loaded.accept(drawable);
						else failed.run();
					},ticket,SystemClock.uptimeMillis());
				}
			});
		}catch(RuntimeException error){
			if(pending.get(owner)==ticket){ cancel(owner); failed.run(); }
		}
	}

	boolean pending(Object owner){ return pending.containsKey(owner); }
	void cancel(Object owner){
		Ticket ticket=pending.remove(owner);
		if(ticket==null) return;
		ticket.cancelled=true; main.removeCallbacksAndMessages(ticket);
		if(ticket.request!=null) ticket.request.cancel();
	}
	void clear(){
		for(Object owner:pending.keySet().toArray()) cancel(owner);
		main.removeCallbacksAndMessages(null);
	}

	int diameter(){ return Math.max(48,Math.round(48*context.getResources().getDisplayMetrics().density)); }
	Bitmap cluster(long count,boolean overview,boolean approximate){
		String label=count<10_000 ? Long.toString(count) : org.joinmastodon.android.ui.utils.UiUtils.abbreviateNumber(count);
		return draw(null,approximate ? "≈"+label : label,overview ? 0xff006962 : 0xff6657cd);
	}

	Bitmap draw(Drawable drawable,String initial){ return draw(drawable,initial,0xff6657cd); }
	private Bitmap draw(Drawable drawable,String initial,int fill){
		int size=diameter();
		Bitmap bitmap=Bitmap.createBitmap(size,size,Bitmap.Config.ARGB_8888);
		Canvas canvas=new Canvas(bitmap); Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
		float center=size/2f, radius=center-3;
		paint.setColor(Color.WHITE); canvas.drawCircle(center,center,center-1,paint);
		paint.setColor(fill); canvas.drawCircle(center,center,radius,paint);
		if(drawable!=null){
			Drawable renderDrawable=drawable;
			Bitmap softwareCopy=null;
			if(drawable instanceof BitmapDrawable bitmapDrawable){
				Bitmap source=bitmapDrawable.getBitmap();
				if(requiresSoftwareCopy(source)){
					softwareCopy=copyForSoftwareCanvas(source);
					renderDrawable=softwareCopy==null ? null : new BitmapDrawable(context.getResources(),softwareCopy);
				}
			}
			int save=canvas.save();
			try{
				Path clip=new Path(); clip.addCircle(center,center,radius,Path.Direction.CW); canvas.clipPath(clip);
				if(renderDrawable!=null){
					Rect original=new Rect(renderDrawable.getBounds());
					try{ renderDrawable.setBounds(3,3,size-3,size-3); renderDrawable.draw(canvas); }
					finally{ renderDrawable.setBounds(original); }
				}
			}finally{
				canvas.restoreToCount(save);
				if(softwareCopy!=null) softwareCopy.recycle();
			}
		}else{
			paint.setColor(Color.WHITE); paint.setTextAlign(Paint.Align.CENTER); paint.setTextSize(size*0.42f);
			float width=paint.measureText(initial);
			if(width>size*.76f) paint.setTextSize(paint.getTextSize()*size*.76f/width);
			canvas.drawText(initial,center,center-(paint.ascent()+paint.descent())/2,paint);
		}
		return bitmap;
	}
}
