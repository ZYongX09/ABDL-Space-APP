package org.joinmastodon.android.ui.views;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.view.ContextThemeWrapper;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;

import org.joinmastodon.android.CompatibilityTestApplication;
import org.joinmastodon.android.MastodonApp;
import org.joinmastodon.android.R;
import org.joinmastodon.android.model.Account;
import org.joinmastodon.android.ui.text.AvatarSpan;
import org.joinmastodon.android.ui.SingleImagePhotoViewerListener;
import org.joinmastodon.android.ui.drawables.AvatarBorderDrawable;
import org.joinmastodon.android.ui.glass.coloros.shape.AvatarSuperellipse;
import org.joinmastodon.android.ui.viewholders.SettingsAccountListItemViewHolder;
import org.joinmastodon.android.ui.viewholders.SimpleListItemViewHolder;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import me.grishka.appkit.utils.V;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk={26,35},application=CompatibilityTestApplication.class,qualifiers="en-w393dp-h852dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class AvatarSuperellipseTest{
	private Context context;

	@Before public void setup(){
		MastodonApp.context=RuntimeEnvironment.getApplication();
		V.setApplicationContext(MastodonApp.context);
		context=new ContextThemeWrapper(MastodonApp.context,R.style.Theme_Mastodon_Light);
	}

	@Test public void profileCurveFollowsTheCubicEquationAtMeasuredBounds(){
		Path path=new Path();
		AvatarSuperellipse.setPath(path,7,13,207,133);
		RectF bounds=new RectF();
		path.computeBounds(bounds,true);
		assertEquals(new RectF(7,13,207,133),bounds);
		float[] sampled=path.approximate(.02f);
		assertTrue(sampled.length>100);
		double diagonal=0;
		for(int i=0;i<sampled.length;i+=3){
			double x=Math.abs((sampled[i+1]-107)/100d), y=Math.abs((sampled[i+2]-73)/60d);
			assertEquals(1d,x*x*x+y*y*y,.002);
			diagonal=Math.max(diagonal,Math.min(x,y));
			if(i<6) continue;
			// Pre-33 path convexity flags may be false for collinear cubic control points.
			float dx=sampled[i-2]-sampled[i-5], dy=sampled[i-1]-sampled[i-4];
			float nextX=sampled[i+1]-sampled[i-2], nextY=sampled[i+2]-sampled[i-1];
			assertTrue("A contour segment turned inward",dx*nextY-dy*nextX>=-.001f);
		}
		assertEquals(Math.pow(.5,1d/3d),diagonal,.001);
		AvatarSuperellipse.setPath(path,0,0,0,100);
		assertTrue(path.isEmpty());
	}

	@Test public void imagePlaceholderPhotoForegroundAndResizeHaveTheSameMask(){
		AvatarImageView avatar=new AvatarImageView(context);
		avatar.setBackgroundColor(Color.RED);
		checkMask(render(avatar,128,128),Color.RED);
		var image=new ColorDrawable(Color.BLUE);
		avatar.setImageDrawable(image);
		checkMask(render(avatar,128,128),Color.BLUE);
		assertSame(image,avatar.getDrawable());
		avatar.setForeground(new ColorDrawable(Color.GREEN));
		checkMask(render(avatar,144,96),Color.GREEN);
		avatar.setAvatarClipping(false);
		assertEquals(Color.GREEN,render(avatar,128,128).getPixel(0,0));
		avatar.setAvatarClipping(true);
		checkMask(render(avatar,96,96),Color.GREEN);
	}

	@Test public void groupedAvatarsClipChildrenAndPlaceholderWithOrWithoutBackground(){
		var frame=new AvatarFrameLayout(context);
		View image=new View(context);
		image.setBackgroundColor(Color.BLUE);
		frame.addView(image,new FrameLayout.LayoutParams(-1,-1));
		checkMask(render(frame,120,120),Color.BLUE);
		frame.setBackgroundColor(Color.RED);
		checkMask(render(frame,120,120),Color.BLUE);
		image.setVisibility(View.GONE);
		checkMask(render(frame,120,120),Color.RED);
	}

	@Test public void sameCurveForBorderAndOpeningTransitionWithoutClippingRegularMedia(){
		var border=new AvatarBorderDrawable(Color.WHITE,6);
		border.setBounds(0,0,128,128);
		var bitmap=Bitmap.createBitmap(128,128,Bitmap.Config.ARGB_8888);
		var canvas=new Canvas(bitmap);
		border.draw(canvas);
		assertEquals(Color.TRANSPARENT,bitmap.getPixel(64,64));
		assertEquals(Color.WHITE,bitmap.getPixel(64,3));
		assertEquals(Color.WHITE,bitmap.getPixel(15,15));
		assertEquals(Color.TRANSPARENT,bitmap.getPixel(6,6));
		var path=new Path();
		var paint=new Paint();
		paint.setColor(Color.RED);
		for(float progress:new float[]{0f,.5f,1f}){
			bitmap.eraseColor(Color.TRANSPARENT);
			AvatarSuperellipse.setPath(path,0,0,128,128,progress);
			canvas.drawPath(path,paint);
			assertEquals(progress==0 ? Color.TRANSPARENT : Color.RED,bitmap.getPixel(10,10));
			assertEquals(progress==1 ? Color.RED : Color.TRANSPARENT,bitmap.getPixel(0,0));
		}
		var avatar=new AvatarImageView(context);
		assertTrue(SingleImagePhotoViewerListener.forAvatar(avatar,avatar,null,()->{},null).usesAvatarTransition());
		assertFalse(new SingleImagePhotoViewerListener(avatar,avatar,null,null,()->{},null,null,null).usesAvatarTransition());
	}

	@Test public void ordinaryGenericSettingsIconsKeepTheirCorners(){
		var parent=new FrameLayout(context);
		ImageView icon=new SimpleListItemViewHolder(context,parent).itemView.findViewById(R.id.icon);
		icon.setImageTintList(null);
		icon.setImageDrawable(new ColorDrawable(Color.BLUE));
		assertEquals(Color.BLUE,render(icon,96,96).getPixel(0,0));
		ImageView avatar=new SettingsAccountListItemViewHolder(context,parent).itemView.findViewById(R.id.icon);
		avatar.setImageDrawable(new ColorDrawable(Color.BLUE));
		checkCircle(render(avatar,96,96),Color.BLUE);
	}

	@Test public void circularAvatarKeepsPlaceholderAndForegroundRoundAcrossResizes(){
		var avatar=new CircularAvatarImageView(context);
		avatar.setBackgroundColor(Color.BLUE);
		checkCircle(render(avatar,88,88),Color.BLUE);
		avatar.setImageDrawable(new ColorDrawable(Color.RED));
		checkCircle(render(avatar,64,64),Color.RED);
		avatar.setForeground(new ColorDrawable(Color.GREEN));
		checkCircle(render(avatar,120,120),Color.GREEN);
		var wide=render(avatar,144,96);
		assertEquals(Color.TRANSPARENT,wide.getPixel(16,48));
		assertEquals(Color.GREEN,wide.getPixel(25,48));
		avatar.setAvatarClipping(false);
		assertEquals(Color.GREEN,render(avatar,96,96).getPixel(0,0));
	}

	@Test public void inlineAccountImageIsCircularAfterFontChanges(){
		Account account=new Account();
		account.avatar=account.avatarStatic="https://example.invalid/avatar.png";
		var span=new AvatarSpan(account);
		var drawable=new ColorDrawable(Color.BLUE){
			@Override public int getIntrinsicWidth(){ return 64; }
			@Override public int getIntrinsicHeight(){ return 64; }
		};
		span.setDrawable(drawable);
		Paint text=new Paint();
		for(int fontSize:new int[]{80,48}){
			text.setTextSize(fontSize);
			int size=span.getSize(text,"x",0,1,null);
			Bitmap bitmap=Bitmap.createBitmap(size,size,Bitmap.Config.ARGB_8888);
			Canvas canvas=new Canvas(bitmap);
			int count=canvas.getSaveCount();
			span.draw(canvas,"x",0,1,0,-4,0,size,text);
			assertEquals(count,canvas.getSaveCount());
			checkCircle(bitmap,Color.BLUE);
		}
	}

	@Test public void avatarSlotsInRealLayoutsClipEvenOnSoftwareQrExport(){
		for(int theme:new int[]{R.style.Theme_Mastodon_Light,R.style.Theme_Mastodon_Dark}){
			var themed=new ContextThemeWrapper(context,theme);
			var inflater=LayoutInflater.from(themed);
			var parent=new FrameLayout(themed);
			ImageView header=inflater.inflate(R.layout.display_item_header,parent,false).findViewById(R.id.avatar);
			header.setImageDrawable(new ColorDrawable(Color.RED));
			checkMask(render(header,96,96),Color.RED);
			for(int[] slot:new int[][]{
					{R.layout.item_conversation,R.id.avatar}, {R.layout.fragment_chat,R.id.peer_avatar},
					{R.layout.fragment_profile_qr,R.id.avatar}, {R.layout.fragment_qq_group_detail,R.id.qq_group_detail_avatar},
					{R.layout.fragment_thread,R.id.avatar}, {R.layout.tab_bar,R.id.tab_profile_ava},
					{R.layout.display_item_audio,R.id.image}, {R.layout.item_autocomplete_user,R.id.photo}}){
				ImageView image=inflater.inflate(slot[0],parent,false).findViewById(slot[1]);
				assertTrue(image instanceof CircularAvatarImageView);
				image.setImageDrawable(new ColorDrawable(Color.RED));
				checkCircle(render(image,96,96),Color.RED);
			}
		}
	}

	@Test public void overlappingPortraitKeepsOnlyTheIntendedClearRing(){
		var avatar=new FamiliarFollowersImageView(context);
		avatar.setImageDrawable(new ColorDrawable(Color.BLUE));
		var bitmap=Bitmap.createBitmap(96,96,Bitmap.Config.ARGB_8888);
		bitmap.eraseColor(Color.GREEN);
		layout(avatar,96,96);
		avatar.draw(new Canvas(bitmap));
		assertEquals(Color.GREEN,bitmap.getPixel(0,0));
		assertEquals(Color.TRANSPARENT,bitmap.getPixel(48,1));
		assertEquals(Color.BLUE,bitmap.getPixel(48,4));
	}

	@Test public void cropperCutoutAndDimLayerMatchTheAvatarNotARoundedRectangle() throws Exception{
		var constructor=Class.forName("org.joinmastodon.android.ui.photoviewer.AvatarCropper$OverlayDrawable").getDeclaredConstructor();
		constructor.setAccessible(true);
		var overlay=(Drawable)constructor.newInstance();
		overlay.setBounds(0,0,256,256);
		var bitmap=Bitmap.createBitmap(256,256,Bitmap.Config.ARGB_8888);
		overlay.draw(new Canvas(bitmap));
		assertEquals(Color.TRANSPARENT,bitmap.getPixel(128,128));
		assertEquals(Color.TRANSPARENT,bitmap.getPixel(56,56));
		assertEquals(0xb3,Color.alpha(bitmap.getPixel(47,47)));
		assertEquals(0xb3,Color.alpha(bitmap.getPixel(0,0)));
	}

	private static void layout(View view,int w,int h){
		view.measure(View.MeasureSpec.makeMeasureSpec(w,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(h,View.MeasureSpec.EXACTLY));
		view.layout(0,0,w,h);
	}

	private static Bitmap render(View view,int w,int h){
		layout(view,w,h);
		var bitmap=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);
		var canvas=new Canvas(bitmap);
		int count=canvas.getSaveCount();
		view.draw(canvas);
		assertEquals(count,canvas.getSaveCount());
		return bitmap;
	}

	private static void checkCircle(Bitmap bitmap,int color){
		int size=bitmap.getWidth();
		assertEquals(size,bitmap.getHeight());
		assertEquals(color,bitmap.getPixel(size/2,size/2));
		assertEquals(color,bitmap.getPixel(size/2,1));
		for(int x:new int[]{-1,1}) for(int y:new int[]{-1,1}){
			assertEquals(color,bitmap.getPixel((int)(size*(1+x*.65)/2),(int)(size*(1+y*.65)/2)));
			assertEquals(Color.TRANSPARENT,bitmap.getPixel((int)(size*(1+x*.76)/2),(int)(size*(1+y*.76)/2)));
		}
	}

	private static void checkMask(Bitmap bitmap,int color){
		int width=bitmap.getWidth(),height=bitmap.getHeight();
		assertEquals(color,bitmap.getPixel(width/2,height/2));
		assertEquals(color,bitmap.getPixel(width/2,1));
		assertEquals(color,bitmap.getPixel(1,height/2));
		for(int x:new int[]{-1,1}) for(int y:new int[]{-1,1}){
			assertEquals(color,bitmap.getPixel((int)(width*(1+x*.75)/2),(int)(height*(1+y*.75)/2)));
			assertEquals(Color.TRANSPARENT,bitmap.getPixel((int)(width*(1+x*.84)/2),(int)(height*(1+y*.84)/2)));
		}
	}
}
