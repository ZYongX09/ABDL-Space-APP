package org.joinmastodon.android.ui.views;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Path;
import android.util.AttributeSet;
import android.widget.ImageView;

import org.joinmastodon.android.ui.glass.coloros.shape.AvatarSuperellipse;

public class AvatarImageView extends ImageView{
	private final Path avatarPath=new Path();
	private boolean avatarClipping=true;

	public AvatarImageView(Context context){ super(context); }
	public AvatarImageView(Context context,AttributeSet attrs){ super(context,attrs); }
	public AvatarImageView(Context context,AttributeSet attrs,int defStyle){ super(context,attrs,defStyle); }

	public void setAvatarClipping(boolean enabled){
		if(avatarClipping==enabled) return;
		avatarClipping=enabled;
		invalidate();
	}

	@Override protected void onSizeChanged(int w,int h,int oldw,int oldh){
		super.onSizeChanged(w,h,oldw,oldh);
		setAvatarPath(avatarPath,w,h);
	}

	void setAvatarPath(Path path,int width,int height){
		AvatarSuperellipse.setPath(path,0,0,width,height);
	}

	@Override public void draw(Canvas canvas){
		if(!avatarClipping || avatarPath.isEmpty()){
			super.draw(canvas);
			return;
		}
		int save=canvas.save();
		try{
			canvas.clipPath(avatarPath);
			super.draw(canvas);
		}finally{
			canvas.restoreToCount(save);
		}
	}
}
