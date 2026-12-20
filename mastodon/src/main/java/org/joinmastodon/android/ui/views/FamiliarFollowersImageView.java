package org.joinmastodon.android.ui.views;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.util.AttributeSet;
import android.widget.ImageView;

import org.joinmastodon.android.ui.glass.coloros.shape.AvatarSuperellipse;
import org.joinmastodon.android.ui.utils.UiUtils;

import me.grishka.appkit.utils.CustomViewHelper;

public class FamiliarFollowersImageView extends ImageView implements CustomViewHelper{
	private final Paint clearPaint=new Paint(Paint.ANTI_ALIAS_FLAG);
	private final Path avatarPath=new Path(), overlapPath=new Path();

	public FamiliarFollowersImageView(Context context){
		this(context, null);
	}

	public FamiliarFollowersImageView(Context context, AttributeSet attrs){
		this(context, attrs, 0);
	}

	public FamiliarFollowersImageView(Context context, AttributeSet attrs, int defStyle){
		super(context, attrs, defStyle);
		UiUtils.setAllPaddings(this, 2);
		clearPaint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.CLEAR));
	}

	@Override
	protected void onSizeChanged(int w, int h, int oldw, int oldh){
		super.onSizeChanged(w, h, oldw, oldh);
		float inset=dp(2);
		AvatarSuperellipse.setPath(avatarPath, inset, inset, w-inset, h-inset);
		AvatarSuperellipse.setPath(overlapPath, 0, 0, w, h);
		// Clear the overlap on the parent's hardware layer, but leave its pixels outside the outer silhouette.
		overlapPath.op(avatarPath, Path.Op.DIFFERENCE);
	}

	@Override
	protected void onDraw(Canvas canvas){
		int save=canvas.save();
		try{
			canvas.clipPath(avatarPath);
			super.onDraw(canvas);
		}finally{
			canvas.restoreToCount(save);
		}
		canvas.drawPath(overlapPath, clearPaint);
	}
}
