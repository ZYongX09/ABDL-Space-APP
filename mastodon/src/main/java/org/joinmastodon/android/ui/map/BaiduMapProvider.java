package org.joinmastodon.android.ui.map;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Point;
import android.os.Bundle;
import android.view.View;
import java.util.function.Consumer;

import com.baidu.mapapi.CoordType;
import com.baidu.mapapi.RequestAuthResultListener;
import com.baidu.mapapi.SDKInitializer;
import com.baidu.mapapi.map.BaiduMap;
import com.baidu.mapapi.map.BitmapDescriptor;
import com.baidu.mapapi.map.BitmapDescriptorFactory;
import com.baidu.mapapi.map.Circle;
import com.baidu.mapapi.map.CircleOptions;
import com.baidu.mapapi.map.Stroke;
import org.joinmastodon.android.R;
import org.joinmastodon.android.ui.utils.UiUtils;
import com.baidu.mapapi.map.MapStatus;
import com.baidu.mapapi.map.MapStatusUpdateFactory;
import com.baidu.mapapi.map.Marker;
import com.baidu.mapapi.map.MarkerOptions;
import com.baidu.mapapi.map.TextureMapView;
import com.baidu.mapapi.model.LatLng;

public final class BaiduMapProvider extends AbstractMapProvider{
	private TextureMapView mapView;
	private BaiduMap map;
	private Circle fuzzCircle;
	private final BaiduMap.OnMarkerClickListener markerClick=marker->{
		Bundle extras=marker.getExtraInfo();
		if(extras!=null) markerClicked(extras.getString("map_marker"));
		return true;
	};
	private final RequestAuthResultListener authListener=(status,message)->{ if(status!=0) fail("sdk_auth_failed"); };

	public BaiduMapProvider(Context context){ super(context); }
	@Override public String providerId(){ return "baidu"; }

	@Override protected void createMap(Bundle state){
		Context app=context.getApplicationContext();
		SDKInitializer.setAgreePrivacy(app,true);
		SDKInitializer.setHttpsEnable(true);
		SDKInitializer.setDebugMode(false);
		SDKInitializer.setCoordType(CoordType.BD09LL);
		SDKInitializer.addAuthResultListener(authListener);
		if(!SDKInitializer.isInitialized()) SDKInitializer.initialize(app);
		mapView=new TextureMapView(context);
		mapView.onCreate(context,state);
		map=mapView.getMap();
		map.setMyLocationEnabled(false);
		mapView.showZoomControls(false);
		map.getUiSettings().setCompassEnabled(true);
		map.setOnMapLoadedCallback(this::loaded);
		map.setOnMapStatusChangeListener(new BaiduMap.OnMapStatusChangeListener(){
			@Override public void onMapStatusChangeStart(MapStatus status){}
			@Override public void onMapStatusChangeStart(MapStatus status,int reason){
				if(reason==BaiduMap.OnMapStatusChangeListener.REASON_GESTURE) cameraMoved();
			}
			@Override public void onMapStatusChange(MapStatus status){ cameraMoved(); }
			@Override public void onMapStatusChangeFinish(MapStatus status){ cameraIdle(); }
		});
		map.setOnMarkerClickListener(markerClick);
		map.setOnMapLongClickListener(latLng->{
			MapCoordinateConverter.Coordinate coordinate=MapCoordinateConverter.bd09ToWgs84(latLng.latitude,latLng.longitude);
			locationSelected(coordinate.latitude(),coordinate.longitude());
		});
		container.addView(mapView,new android.widget.FrameLayout.LayoutParams(-1,-1));
	}

	private LatLng toSdk(double lat,double lng){
		MapCoordinateConverter.Coordinate coordinate=MapCoordinateConverter.wgs84ToBd09(lat,lng);
		return new LatLng(coordinate.latitude(),coordinate.longitude());
	}
	@Override protected void moveCamera(CameraState camera){
		map.setMapStatus(MapStatusUpdateFactory.newLatLngZoom(toSdk(camera.centerLat(),camera.centerLng()),Math.max(4,Math.min(21,camera.zoom()))));
	}
	@Override protected CameraState readCamera(){
		MapStatus status=map.getMapStatus();
		if(status==null || status.target==null || mapView.getWidth()<1 || mapView.getHeight()<1) return requestedCamera;
		return cameraAt(MapCoordinateConverter.bd09ToWgs84(status.target.latitude,status.target.longitude),Math.round(status.zoom));
	}
	@Override protected int maxZoom(){ return Math.min(21,Math.round(map.getMaxZoomLevel())); }
	@Override protected MapProjection.Viewport viewport(){
		var projection=map.getProjection();
		if(projection==null) return null;
		return new MapProjection.Viewport(mapView.getWidth(),mapView.getHeight(),(lat,lng)->{
			Point point=projection.toScreenLocation(toSdk(lat,lng));
			return point==null ? null : new MapProjection.Pixel(point.x,point.y);
		},(x,y)->{
			LatLng point=projection.fromScreenLocation(new Point(x,y));
			return point==null ? null : MapCoordinateConverter.bd09ToWgs84(point.latitude,point.longitude);
		});
	}

	@Override protected void applyContentInsets(){
		if(map!=null) map.setViewPadding(0,contentTopInset,0,contentBottomInset);
	}
	@Override protected void applyFuzzArea(){
		if(map==null || fuzzPoint==null) { if(fuzzCircle!=null){ fuzzCircle.remove(); fuzzCircle=null; } return; }
		MapCoordinateConverter.Coordinate center=MapCoordinateConverter.wgs84ToBd09(fuzzPoint.lat,fuzzPoint.lng);
		int radius="5km".equals(fuzzPoint.precisionLevel)?5000:"1km".equals(fuzzPoint.precisionLevel)?1000:"200m".equals(fuzzPoint.precisionLevel)?200:20000;
		int primary=UiUtils.getThemeColor(context,R.attr.colorM3Primary);
		int fill=(primary&0x00ffffff)|0x18000000;
		int stroke=(primary&0x00ffffff)|0x66000000;
		if(fuzzCircle==null) fuzzCircle=(Circle)map.addOverlay(new CircleOptions().center(new LatLng(center.latitude(),center.longitude())).radius(radius).fillColor(fill).stroke(new Stroke(2,stroke)));
		else { fuzzCircle.setCenter(new LatLng(center.latitude(),center.longitude())); fuzzCircle.setRadius(radius); }
	}
	@Override public void requestSnapshot(Consumer<Bitmap> callback){
		if(map==null || destroyed || !isReady()){ callback.accept(null); return; }
		long token=beginSnapshot(); if(token==0){ callback.accept(null); return; }
		map.snapshot(bitmap->{ if(finishSnapshot(token) && !destroyed) callback.accept(bitmap); });
	}
	@Override protected MarkerHandle addMarker(String token,double lat,double lng,Bitmap icon){
		BitmapDescriptor initial=BitmapDescriptorFactory.fromBitmap(icon);
		Bundle extras=new Bundle(); extras.putString("map_marker",token);
		Marker marker;
		try{
			marker=(Marker)map.addOverlay(new MarkerOptions().position(toSdk(lat,lng)).icon(initial).anchor(0.5f,0.5f).extraInfo(extras));
			if(marker==null) throw new IllegalStateException("Marker unavailable");
		}catch(RuntimeException error){ initial.recycle(); throw error; }
		return new MarkerHandle(){
			private BitmapDescriptor descriptor=initial;
			@Override public void position(double latitude,double longitude){ marker.setPosition(toSdk(latitude,longitude)); }
			@Override public void icon(Bitmap bitmap){
				BitmapDescriptor replacement=BitmapDescriptorFactory.fromBitmap(bitmap);
				try{ marker.setIcon(replacement); }catch(RuntimeException error){ replacement.recycle(); throw error; }
				descriptor.recycle(); descriptor=replacement;
			}
			@Override public void selected(boolean selected){ marker.setZIndex(selected?2:1); }
			@Override public void remove(){ try{ marker.remove(); }finally{ descriptor.recycle(); } }
		};
	}
	@Override public View getSampleSource(){ return mapView; }
	@Override protected void resumeMap(){ if(mapView!=null){ SDKInitializer.onForeground(); mapView.onResume(); } }
	@Override protected void pauseMap(){ if(mapView!=null) mapView.onPause(); }
	@Override protected void saveMap(Bundle state){ if(mapView!=null) mapView.onSaveInstanceState(state); }
	@Override protected void destroyMap(){
		SDKInitializer.removeAuthResultListener(authListener);
		if(map!=null){ map.removeMarkerClickListener(markerClick); map.setOnMapLoadedCallback(null); map.setOnMapStatusChangeListener(null); map.setOnMapLongClickListener(null); }
		if(mapView!=null) mapView.onDestroy();
		map=null; mapView=null;
	}
}
