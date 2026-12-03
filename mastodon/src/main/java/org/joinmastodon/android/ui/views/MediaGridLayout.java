package org.joinmastodon.android.ui.views;

import android.content.Context;
import android.util.AttributeSet;
import android.view.View;
import android.view.ViewGroup;

import org.joinmastodon.android.ui.PhotoLayoutHelper;

import me.grishka.appkit.utils.V;

public class MediaGridLayout extends ViewGroup{
	private static final String TAG="MediaGridLayout";

	public static final int MAX_WIDTH=400; // dp
	private static final int GAP=2; // dp
	private PhotoLayoutHelper.TiledLayoutResult tiledLayout;
	private final Measurement measurement=new Measurement();

	public MediaGridLayout(Context context){
		this(context, null);
	}

	public MediaGridLayout(Context context, AttributeSet attrs){
		this(context, attrs, 0);
	}

	public MediaGridLayout(Context context, AttributeSet attrs, int defStyle){
		super(context, attrs, defStyle);

	}

	@Override
	protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec){
		if(tiledLayout==null){
			setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), 0);
			return;
		}
		int availableWidth=MeasureSpec.getSize(widthMeasureSpec);
		measurement.update(tiledLayout, availableWidth);
		for(int i=0;i<getChildCount();i++){
			View child=getChildAt(i);
			var tile=((LayoutParams) child.getLayoutParams()).tile;
			child.measure(measurement.tileWidth(tile) | MeasureSpec.EXACTLY, measurement.tileHeight(tile) | MeasureSpec.EXACTLY);
		}

		setMeasuredDimension(availableWidth, measurement.height);
	}

	@Override
	protected void onLayout(boolean changed, int l, int t, int r, int b){
		if(tiledLayout==null || measurement.rowStarts==null)
			return;

		int maxWidth=V.dp(MAX_WIDTH);
		if(tiledLayout.width<PhotoLayoutHelper.MAX_WIDTH){
			maxWidth=Math.round((r-l)*(tiledLayout.width/(float)PhotoLayoutHelper.MAX_WIDTH));
		}
		int xOffset=0;
		if(r-l>maxWidth){
			xOffset=(r-l)/2-maxWidth/2;
		}


		for(int i=0;i<getChildCount();i++){
			View child=getChildAt(i);
			var tile=((LayoutParams) child.getLayoutParams()).tile;
			int left=measurement.tileLeft(tile)+xOffset, top=measurement.tileTop(tile);
			child.layout(left, top, left+measurement.tileWidth(tile), top+measurement.tileHeight(tile));
		}
	}

	/** The same pixel geometry is used for child measurement and image decode requests. */
	public static final class Measurement{
		private int height;
		private int[] columnStarts, columnEnds, rowStarts, rowEnds;

		public void update(PhotoLayoutHelper.TiledLayoutResult layout, int availableWidth){
			int width=Math.min(V.dp(MAX_WIDTH), Math.max(0, availableWidth));
			height=Math.round(width*(layout.height/(float)PhotoLayoutHelper.MAX_WIDTH));
			if(layout.width<PhotoLayoutHelper.MAX_WIDTH)
				width=Math.round(width*(layout.width/(float)PhotoLayoutHelper.MAX_WIDTH));
			if(rowStarts==null || rowStarts.length<layout.rowSizes.length){
				rowStarts=new int[layout.rowSizes.length];
				rowEnds=new int[layout.rowSizes.length];
			}
			if(columnStarts==null || columnStarts.length<layout.columnSizes.length){
				columnStarts=new int[layout.columnSizes.length];
				columnEnds=new int[layout.columnSizes.length];
			}
			int gap=V.dp(GAP);
			measureAxis(layout.columnSizes, layout.width, width, gap, columnStarts, columnEnds);
			measureAxis(layout.rowSizes, layout.height, height, gap, rowStarts, rowEnds);
		}

		private static void measureAxis(int[] sizes, int originalLength, int length, int gap, int[] starts, int[] ends){
			int offset=0;
			for(int i=0;i<sizes.length;i++){
				starts[i]=Math.min(offset, length);
				offset+=Math.round(sizes[i]/(float)originalLength*length);
				ends[i]=Math.min(offset, length);
				offset+=gap;
			}
			ends[sizes.length-1]=length;
		}

		private int tileLeft(PhotoLayoutHelper.TiledLayoutResult.Tile tile){ return columnStarts[tile.startCol]; }
		private int tileTop(PhotoLayoutHelper.TiledLayoutResult.Tile tile){ return rowStarts[tile.startRow]; }
		public int tileWidth(PhotoLayoutHelper.TiledLayoutResult.Tile tile){
			return columnEnds[tile.startCol+Math.max(1, tile.colSpan)-1]-tileLeft(tile);
		}
		public int tileHeight(PhotoLayoutHelper.TiledLayoutResult.Tile tile){
			return rowEnds[tile.startRow+Math.max(1, tile.rowSpan)-1]-tileTop(tile);
		}
	}

	public void setTiledLayout(PhotoLayoutHelper.TiledLayoutResult tiledLayout){
		this.tiledLayout=tiledLayout;
		requestLayout();
	}

	public static class LayoutParams extends ViewGroup.LayoutParams{
		public PhotoLayoutHelper.TiledLayoutResult.Tile tile;

		public LayoutParams(PhotoLayoutHelper.TiledLayoutResult.Tile tile){
			super(WRAP_CONTENT, WRAP_CONTENT);
			this.tile=tile;
		}
	}
}
