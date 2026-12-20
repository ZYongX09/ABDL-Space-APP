package org.joinmastodon.android.ui.views;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Path;
import android.util.AttributeSet;
import android.widget.FrameLayout;

import org.joinmastodon.android.ui.glass.coloros.shape.AvatarSuperellipse;

public class AvatarFrameLayout extends FrameLayout{
	private final Path avatarPath=new Path();

	public AvatarFrameLayout(Context context){ this(context,null); }
	public AvatarFrameLayout(Context context,AttributeSet attrs){
		super(context,attrs);
		// Always pass children through draw(), even in a slot with no background.
		setWillNotDraw(false);
	}

	@Override protected void onSizeChanged(int w,int h,int oldw,int oldh){
		super.onSizeChanged(w,h,oldw,oldh);
		AvatarSuperellipse.setPath(avatarPath,0,0,w,h);
	}

	@Override public void draw(Canvas canvas){
		int save=canvas.save();
		try{
			canvas.clipPath(avatarPath);
			super.draw(canvas);
		}finally{
			canvas.restoreToCount(save);
		}
	}
}
