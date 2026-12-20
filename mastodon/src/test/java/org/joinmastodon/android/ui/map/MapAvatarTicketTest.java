package org.joinmastodon.android.ui.map;

import android.graphics.Bitmap;
import android.graphics.drawable.ColorDrawable;
import android.widget.ImageView;

import org.joinmastodon.android.CompatibilityTestApplication;
import org.joinmastodon.android.model.map.MapModels;
import org.joinmastodon.android.ui.views.CircularAvatarImageView;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;
import org.robolectric.shadows.ShadowLooper;

import java.util.ArrayList;
import java.util.List;

import me.grishka.appkit.imageloader.ImageCache;
import me.grishka.appkit.imageloader.ImageLoaderCallback;
import me.grishka.appkit.imageloader.requests.ImageLoaderRequest;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=35,qualifiers="mdpi",application=CompatibilityTestApplication.class)
@LooperMode(LooperMode.Mode.PAUSED)
public class MapAvatarTicketTest{
	private static final class Renderer extends MapAvatarRenderer{
		ImageLoaderRequest lastRequest;
		ImageLoaderCallback lastCallback;
		Renderer(){ super(RuntimeEnvironment.getApplication()); }
		@Override ImageCache.PendingImageRequest request(ImageLoaderRequest request,ImageLoaderCallback callback){
			lastRequest=request; lastCallback=callback; return null;
		}
	}
	private final List<Bitmap> delivered=new ArrayList<>();
	private Renderer renderer;
	private MapModels.Point person;
	@Before public void setup(){
		renderer=new Renderer(); person=new MapModels.Point(); person.id="point";
		person.account=new MapModels.Account(); person.account.id="person"; person.account.username="Sample";
		person.account.avatar="https://example.invalid/avatar.png";
	}
	@Test public void everyPlaceholderBranchInvalidatesEvenAnAlreadyPostedPhoto(){
		for(int branch=0;branch<4;branch++){
			MapModels.Account account=person.account;
			person.anonymous=false; account.avatar="https://example.invalid/avatar.png";
			renderer.render(person,delivered::add); assertTrue(renderer.pending(person.id));
			var old=renderer.lastCallback; var request=renderer.lastRequest;
			old.onImageLoaded(request,new ColorDrawable(0xffff0000));
			switch(branch){
				case 0 -> person.anonymous=true;
				case 1 -> person.account=null;
				case 2 -> account.avatar="";
				case 3 -> account.avatar="http://example.invalid/insecure";
			}
			renderer.render(person,delivered::add); assertFalse(renderer.pending(person.id));
			old.onImageLoaded(request,new ColorDrawable(0xffff0000)); ShadowLooper.idleMainLooper();
			assertEquals(2,delivered.size()); delivered.forEach(Bitmap::recycle); delivered.clear(); person.account=account;
		}
	}
	@Test public void delayedFailureCannotInvalidateReplacementAndClearCancelsPostedDelivery(){
		renderer.render(person,delivered::add); var stale=renderer.lastCallback; var request=renderer.lastRequest;
		person.account.avatar="https://example.invalid/next.png"; renderer.render(person,delivered::add);
		stale.onImageLoadingFailed(request,new IllegalStateException()); ShadowLooper.idleMainLooper();
		assertTrue(renderer.pending(person.id));
		renderer.lastCallback.onImageLoaded(renderer.lastRequest,new ColorDrawable(0xff00ff00));
		renderer.clear(); ShadowLooper.idleMainLooper(); assertFalse(renderer.pending(person.id));
		assertEquals(2,delivered.size()); delivered.forEach(Bitmap::recycle);
	}
	@Test public void recycledCircularViewRejectsOldResponsesAndAcceptsOnlyItsNextBinding(){
		ImageView avatar=new CircularAvatarImageView(RuntimeEnvironment.getApplication());
		renderer.bind(avatar,person,48); var old=renderer.lastCallback; var request=renderer.lastRequest;
		assertTrue(renderer.pending(avatar)); renderer.unbind(avatar); assertNull(avatar.getDrawable());
		old.onImageLoaded(request,new ColorDrawable(0xff00ff00)); ShadowLooper.idleMainLooper(); assertNull(avatar.getDrawable());
		renderer.bind(avatar,person,48); var latest=new ColorDrawable(0xffaa0000);
		renderer.lastCallback.onImageLoaded(renderer.lastRequest,latest); ShadowLooper.idleMainLooper();
		assertSame(latest,avatar.getDrawable()); assertFalse(renderer.pending(avatar));
		person.anonymous=true; renderer.bind(avatar,person,48); assertNotSame(latest,avatar.getDrawable());
		assertNull(MapAvatarRenderer.key(person).accountId()); assertNull(MapAvatarRenderer.key(person).url());
		renderer.unbind(avatar);
	}
}
