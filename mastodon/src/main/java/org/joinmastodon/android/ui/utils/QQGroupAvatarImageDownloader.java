package org.joinmastodon.android.ui.utils;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.net.Uri;

import org.joinmastodon.android.MastodonApp;
import org.joinmastodon.android.api.cache.HomeTimelineSnapshot;
import org.joinmastodon.android.api.session.AccountSession;
import org.joinmastodon.android.api.session.AccountSessionManager;
import org.joinmastodon.android.api.session.ContentAccessCoordinator;
import org.joinmastodon.android.model.Token;
import org.joinmastodon.android.qqgroups.QQGroupSource;

import java.io.IOException;
import java.util.Objects;
import java.util.Set;

import me.grishka.appkit.imageloader.ImageCache;
import me.grishka.appkit.imageloader.downloaders.ImageDownloader;
import me.grishka.appkit.imageloader.requests.ImageLoaderRequest;
import me.grishka.appkit.imageloader.requests.UrlImageLoaderRequest;
import okhttp3.Call;
import okhttp3.Response;

/** Small memory-only avatars. A group URL cannot fall through to the generic redirecting downloader. */
public final class QQGroupAvatarImageDownloader extends ImageDownloader{
	private static final Set<String> FORMATS=Set.of("image/jpeg","image/png","image/webp","image/gif");

	public static ImageLoaderRequest request(String accountID,String groupNumber,String avatarUrl,int sizePx){
		if(accountID==null || !QQGroupSource.isAvatarFor(avatarUrl,groupNumber)) return null;
		AccountSession session=AccountSessionManager.getInstance().tryGetAccount(accountID);
		if(session==null || session.token==null || session.token.accessToken==null) return null;
		Scoped request=new Scoped(session,avatarUrl,Math.max(1,Math.min(256,sizePx)));
		return request.current() ? request : null;
	}

	public static boolean accepts(ImageLoaderRequest request){ return request instanceof Scoped scoped && scoped.current(); }
	@Override public boolean needsDiskCache(){ return false; }
	@Override public boolean canHandleRequest(ImageLoaderRequest request){
		return request instanceof UrlImageLoaderRequest url && "p.qlogo.cn".equals(url.uri.getHost())
				&& url.uri.getEncodedPath()!=null && url.uri.getEncodedPath().startsWith("/gh/");
	}

	@Override public Drawable getDrawable(ImageLoaderRequest request,boolean decode,ImageCache.ImageDownloadInfo info) throws IOException{
		if(!(request instanceof Scoped scoped) || !scoped.current()) throw unavailable();
		if(!decode) return null;
		String url=scoped.uri.toString();
		Call call=QQGroupSource.newCall(url,"image/png,image/jpeg,image/webp,image/gif");
		if(info!=null) info.httpCall=call;
		try(Response response=call.execute()){
			var body=response.body();
			if(!scoped.current() || !response.isSuccessful() || !url.equals(response.request().url().toString())
					|| body==null || body.contentType()==null || !FORMATS.contains(body.contentType().type()+"/"+body.contentType().subtype())) throw unavailable();
			byte[] data=QQGroupSource.readBytes(body,512*1024);
			if(!scoped.current()) throw unavailable();
			BitmapFactory.Options options=new BitmapFactory.Options();
			options.inJustDecodeBounds=true;
			BitmapFactory.decodeByteArray(data,0,data.length,options);
			if(options.outWidth<=0 || options.outHeight<=0 || options.outWidth>1536 || options.outHeight>1536) throw unavailable();
			options.inJustDecodeBounds=false;
			int size=Math.max(options.outWidth,options.outHeight);
			options.inSampleSize=1;
			while(size/(options.inSampleSize*2)>=scoped.desiredMaxWidth) options.inSampleSize*=2;
			Bitmap bitmap=BitmapFactory.decodeByteArray(data,0,data.length,options);
			if(bitmap==null) throw unavailable();
			if(!scoped.current()){ bitmap.recycle(); throw unavailable(); }
			return new BitmapDrawable(MastodonApp.context.getResources(),bitmap);
		}catch(IOException failed){ throw unavailable(); }
		finally{ if(info!=null) info.httpCall=null; }
	}

	private static IOException unavailable(){ return new IOException("QQ group avatar unavailable"); }

	private static final class Scoped extends UrlImageLoaderRequest{
		final AccountSession session;
		final Token token;
		final String value, scope;
		final ContentAccessCoordinator.Owner gate;
		Scoped(AccountSession session,String uri,int size){
			super(Bitmap.Config.ARGB_8888,size,size,java.util.List.of(),Uri.parse(uri));
			this.session=session; token=session.token; value=token.accessToken;
			gate=ContentAccessCoordinator.applies(session) ? session.getContentAccessCoordinator().capture() : null;
			scope=gate==null ? HomeTimelineSnapshot.identity(session.getID(),value) : gate.mediaMemoryScope();
		}
		boolean current(){ return AccountSessionManager.getInstance().getLastActiveAccount()==session
				&& session.token==token && Objects.equals(value,token.accessToken)
				&& (!ContentAccessCoordinator.applies(session) || gate!=null && gate.canFetchMedia()); }
		@Override public String getMemoryCacheKey(){ return super.getMemoryCacheKey()+"/qq-group-"+scope; }
		@Override public String getDiskCacheKey(){ return okio.ByteString.encodeUtf8(getMemoryCacheKey()).sha256().hex(); }
		@Override public boolean equals(Object other){ return other instanceof Scoped value && scope.equals(value.scope) && super.equals(other); }
		@Override public int hashCode(){ return Objects.hash(super.hashCode(),scope); }
		@Override public boolean sourcesEqual(ImageLoaderRequest other){ return other instanceof Scoped value && scope.equals(value.scope) && super.sourcesEqual(other); }
	}
}
