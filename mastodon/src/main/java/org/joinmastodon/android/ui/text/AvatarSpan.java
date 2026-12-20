package org.joinmastodon.android.ui.text;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;

import org.joinmastodon.android.model.Account;
import org.joinmastodon.android.model.Emoji;

import androidx.annotation.NonNull;

public class AvatarSpan extends CustomEmojiSpan{
	private final Path avatarPath=new Path();
	private int avatarSize;

	public AvatarSpan(Account account){
		//this is a hacky solution to allow loading of avatars in the middle of strings,
		//using already existing code for loading emojis
		super(new Emoji(account.avatarStatic, account.avatar, account.avatarStatic));
	}

	@Override
	public void draw(@NonNull Canvas canvas, CharSequence text, int start, int end, float x, int top, int y, int bottom, @NonNull Paint paint){
		if(drawable==null)
			return;
		top += 4;
		int size=Math.round(paint.descent()-paint.ascent());
		Rect bounds=drawable.getBounds();
		int dw=drawable.getIntrinsicWidth();
		int dh=drawable.getIntrinsicHeight();
		if(size<=0 || dw<=0 || dh<=0) return;
		if(bounds.left!=0 || bounds.top!=0 || bounds.right!=dw || bounds.bottom!=dh){
			drawable.setBounds(0, 0, dw, dh);
		}
		if(avatarSize!=size){
			float radius=size/2f;
			avatarPath.rewind();
			avatarPath.addCircle(radius,radius,radius,Path.Direction.CW);
			avatarSize=size;
		}
		int save=canvas.save();
		try{
			canvas.translate(x,top);
			canvas.clipPath(avatarPath);
			canvas.scale(size/(float)dw,size/(float)dh);
			drawableForCanvas(canvas).draw(canvas);
		}finally{
			canvas.restoreToCount(save);
		}
	}

}
