package org.joinmastodon.android.ui.views;

import android.content.Context;
import android.graphics.Path;
import android.util.AttributeSet;

public final class CircularAvatarImageView extends AvatarImageView{
	public CircularAvatarImageView(Context context){ super(context); }
	public CircularAvatarImageView(Context context,AttributeSet attrs){ super(context,attrs); }
	public CircularAvatarImageView(Context context,AttributeSet attrs,int defStyle){ super(context,attrs,defStyle); }

	@Override void setAvatarPath(Path path,int width,int height){
		path.rewind();
		path.addCircle(width*.5f,height*.5f,Math.min(width,height)*.5f,Path.Direction.CW);
	}
}
