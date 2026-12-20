package org.joinmastodon.android.ui.views;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.util.AttributeSet;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;

import org.joinmastodon.android.R;
import org.joinmastodon.android.ui.glass.coloros.shape.AvatarSuperellipse;

import androidx.annotation.Nullable;
import me.grishka.appkit.utils.CustomViewHelper;

public class AvatarPileView extends LinearLayout implements CustomViewHelper{
	public final ImageView[] avatars=new ImageView[3];
	private final Paint borderPaint=new Paint(Paint.ANTI_ALIAS_FLAG);
	private final Path borderPath=new Path();

	public AvatarPileView(Context context){
		super(context);
		init();
	}

	public AvatarPileView(Context context, @Nullable AttributeSet attrs){
		super(context, attrs);
		init();
	}

	public AvatarPileView(Context context, @Nullable AttributeSet attrs, int defStyleAttr){
		super(context, attrs, defStyleAttr);
		init();
	}

	private void init(){
		setLayerType(LAYER_TYPE_HARDWARE, null);
		setPaddingRelative(dp(16), 0, 0, 0);
		setClipToPadding(false);
		int size=dp(32), gap=dp(2);
		AvatarSuperellipse.setPath(borderPath,-gap,-gap,size+gap,size+gap);
		for(int i=0;i<avatars.length;i++){
			ImageView ava=new AvatarImageView(getContext());
			ava.setScaleType(ImageView.ScaleType.CENTER_CROP);
			ava.setImageResource(R.drawable.image_placeholder);
			ava.setPivotX(dp(16));
			ava.setPivotY(dp(32));
			ava.setRotation((avatars.length-1-i)*(-2f));
			LayoutParams lp=new LayoutParams(size, size);
			lp.gravity=Gravity.CENTER_VERTICAL;
			if(i<avatars.length-1)
				lp.setMarginEnd(dp(-16));
			addView(ava, lp);
			avatars[avatars.length-1-i]=ava;
		}
		borderPaint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.CLEAR));
	}

	public void setVisibleAvatarCount(int count){
		for(int i=0;i<avatars.length;i++){
			avatars[i].setVisibility(i<count ? VISIBLE : INVISIBLE);
		}
	}

	@Override
	protected boolean drawChild(Canvas canvas, View child, long drawingTime){
		int save=canvas.save();
		canvas.translate(child.getLeft(),child.getTop());
		canvas.concat(child.getMatrix());
		canvas.drawPath(borderPath,borderPaint);
		canvas.restoreToCount(save);
		return super.drawChild(canvas, child, drawingTime);
	}
}
