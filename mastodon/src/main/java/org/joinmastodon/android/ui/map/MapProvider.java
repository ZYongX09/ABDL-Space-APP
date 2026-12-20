package org.joinmastodon.android.ui.map;

import android.os.Bundle;
import android.view.View;

import java.util.Collections;
import java.util.List;
import java.util.function.Consumer;
import android.graphics.Bitmap;

import org.joinmastodon.android.model.map.MapModels;

/** Providers consume protected WGS84 points; SDK coordinates stay inside the adapter. */
public interface MapProvider{
	interface Listener{
		void onCameraIdle(CameraState camera);
		void onMarkerClick(MapModels.Point point);
		/** Expand a coincident group (or at the zoom limit); otherwise zoom towards the group. */
		default void onClusterClick(List<MapModels.Point> members,boolean expandList){}
		void onProviderError(String code);
		default void onMapReady(){}
		default void onLocationSelected(double latitude, double longitude){}
		/** Camera changed for any reason; gesture filtering happens at the caller. */
		default void onCameraMove(){}
	}
	record CameraState(double minLat, double minLng, double maxLat, double maxLng,
			double centerLat, double centerLng, int zoom, String regionId){}
	View getView();
	/** The view whose rendered content the glass samples live (Texture map view), or null. */
	default View getSampleSource(){ return null; }
	void initialize(Listener listener);
	void setCamera(CameraState camera);
	CameraState getCamera();
	/** WGS84 envelope for coarse coverage only. West > east crosses the antimeridian. */
	default CameraState coverageCamera(CameraState camera){ return camera; }
	/** False if the current envelope or even one candidate could not be projected reliably. */
	default boolean isProjectionComplete(){ return true; }
	/** Unique, in-view people; SDK adapters test marker centers against their projection. */
	default List<MapModels.Point> visiblePoints(List<MapModels.Point> candidates,CameraState camera){
		return MapProjection.inBounds(candidates,camera);
	}
	void render(List<MapModels.Point> points);
	void clear();
	void destroy();
	default String providerId(){ return "fake"; }
	default boolean isReady(){ return true; }
	default void onCreate(Bundle state){}
	default void onStart(){}
	default void onResume(){}
	default void onPause(){}
	default void onSaveInstanceState(Bundle state){}
	default void onLowMemory(){}
	default void requestSnapshot(Consumer<Bitmap> callback){ callback.accept(null); }
	default void setContentInsets(int top,int bottom){}
	default void selectPoint(String id){}
	default void showFuzzArea(MapModels.Point point){}
	default void renderSafe(List<MapModels.Point> points){ render(points==null ? Collections.emptyList() : points); }
}
