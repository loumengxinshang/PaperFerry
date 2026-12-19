package lab.ns2;

import android.graphics.*;
import android.view.View;
import android.widget.*;
import java.io.InputStream;
import java.io.IOException;

/** Only the Switch portion of the bundled tutorial. Never display its example port. */
final class GuidePicture extends View {
    private Bitmap screen;
    private final Rect bounds=new Rect(0,0,1040,520);
    private final Paint pen=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG);
    private String port;
    private int focus;
    public GuidePicture(android.content.Context context){
        super(context);
        setContentDescription("主机代理设置示意图，依次为开关、服务器、端口和自动验证");
    }
    @SuppressWarnings("deprecation")
    static void add(Ui ui,LinearLayout parent,Portal proxy){
        try(InputStream source=ui.a.getResources().openRawResource(R.raw.pf_guide_proxy)){
            BitmapRegionDecoder decoder=BitmapRegionDecoder.newInstance(source,false);
            if(decoder==null)return;
            Bitmap bitmap;
            try{bitmap=decoder.decodeRegion(new Rect(20,580,1060,1100),new BitmapFactory.Options());}
            finally{decoder.recycle();}
            if(bitmap==null)return;
            LinearLayout card=ui.tile(parent);
            GuidePicture image=new GuidePicture(ui.a);
            image.screen=bitmap;image.port=proxy==null?"端口":String.valueOf(proxy.port);
            card.addView(image,ui.params(ui.F,ui.W,6));
            String[] rows={"开启代理服务器设置","服务器填写手机热点网关","端口以手机显示为准","关闭自动验证"};
            TextView caption=ui.label(card,rows[0],14,ui.accent,true);
            ui.pair(card,"上一项",()->image.move(-1,rows,caption),"下一项",()->image.move(1,rows,caption));
        }catch(IOException ignored){/* The written directions are always available. */}
    }
    private void move(int delta,String[] rows,TextView caption){
        focus=(focus+delta+rows.length)%rows.length;caption.setText(rows[focus]);invalidate();
    }
    @Override protected void onMeasure(int width,int height){
        int w=MeasureSpec.getSize(width);setMeasuredDimension(w,w/2);
    }
    @Override protected void onDraw(Canvas canvas){
        if(screen==null)return;
        int save=canvas.save();
        canvas.scale(getWidth()/1040f,getHeight()/520f);
        canvas.drawBitmap(screen,null,bounds,pen);
        pen.setStyle(Paint.Style.FILL);pen.setColor(0xff006c59);
        canvas.drawRoundRect(788,295,938,375,9,9,pen);
        pen.setTextAlign(Paint.Align.CENTER);pen.setTextSize(37);pen.setColor(Color.WHITE);
        canvas.drawText(port,863,348,pen);
        float top=86+focus*101;
        pen.setStyle(Paint.Style.STROKE);pen.setStrokeWidth(7);pen.setColor(0xff007863);
        canvas.drawRoundRect(33,top,974,top+95,15,15,pen);
        canvas.restoreToCount(save);
    }
}
