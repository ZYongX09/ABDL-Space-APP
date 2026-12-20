package org.joinmastodon.android.ui.drawables;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;

import org.joinmastodon.android.ui.glass.coloros.shape.AvatarSuperellipse;

public final class AvatarBorderDrawable extends Drawable{
	private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
	private final Path path=new Path(), inner=new Path();
	private final int color;
	private final float width;

	public AvatarBorderDrawable(int color,float width){
		this.color=color;
		this.width=width;
		paint.setColor(color);
	}

	@Override protected void onBoundsChange(Rect bounds){
		AvatarSuperellipse.setPath(path,bounds.left,bounds.top,bounds.right,bounds.bottom);
		path.setFillType(Path.FillType.EVEN_ODD);
		if(width<=0 || width*2>=Math.min(bounds.width(),bounds.height())) return;
		AvatarSuperellipse.setPath(inner,bounds.left+width,bounds.top+width,bounds.right-width,bounds.bottom-width);
		path.addPath(inner);
	}

	@Override public void draw(Canvas canvas){
		if(width>0) canvas.drawPath(path,paint);
	}

	@Override public void setAlpha(int alpha){ paint.setAlpha((color>>>24)*alpha/255); invalidateSelf(); }
	@Override public void setColorFilter(ColorFilter filter){ paint.setColorFilter(filter); invalidateSelf(); }
	@Override public int getOpacity(){ return PixelFormat.TRANSLUCENT; }
}
