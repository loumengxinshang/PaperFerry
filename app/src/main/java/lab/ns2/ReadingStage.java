package lab.ns2;

import android.content.Context;
import android.graphics.Rect;
import android.view.*;
import android.widget.FrameLayout;

/** Physical window containing one logical reading surface. Android dispatches
 * touch, including all pointers, through the child's inverse transform. */
final class ReadingStage extends FrameLayout {
    final FrameLayout surface;
    int direction;
    ReadingStage(Context context){
        super(context);
        surface=new FrameLayout(context);
        setClipChildren(false);
        addView(surface,new LayoutParams(-1,-1));
    }
    void rotateTo(int value){
        if(direction==value)return;
        direction=value;
        requestLayout();requestApplyInsets();
    }
    int logicalWidth(int angle){return angle==0?getWidth():getHeight();}
    int logicalHeight(int angle){return angle==0?getHeight():getWidth();}
    Rect margins(int left,int top,int right,int bottom){
        if(direction==1)return new Rect(top,right,bottom,left);
        if(direction==2)return new Rect(bottom,left,top,right);
        return new Rect(left,top,right,bottom);
    }
    @Override protected void onMeasure(int width,int height){
        int w=MeasureSpec.getSize(width),h=MeasureSpec.getSize(height);
        setMeasuredDimension(w,h);
        surface.measure(MeasureSpec.makeMeasureSpec(direction==0?w:h,MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(direction==0?h:w,MeasureSpec.EXACTLY));
    }
    @Override protected void onLayout(boolean changed,int l,int t,int r,int b){
        int w=surface.getMeasuredWidth(),h=surface.getMeasuredHeight();
        surface.setPivotX(0);surface.setPivotY(0);
        surface.setTranslationX(direction==1?h:0);
        surface.setTranslationY(direction==2?w:0);
        surface.setRotation(direction==1?90:direction==2?-90:0);
        surface.layout(0,0,w,h);
    }
}
