package lab.ns2;

import android.hardware.input.InputManager;
import android.os.SystemClock;
import android.view.*;
import static android.view.KeyEvent.*;
import static lab.ns2.Reading.*;

/** Optional Android controller input in logical reading coordinates.
 * The volume-key repeat path remains in NativeReader. */
final class ReaderPad implements InputManager.InputDeviceListener {
    final NativeReader host;
    final Paper paper;
    final InputManager devices;
    int triggers,vertical,driver=-1;
    boolean combined,held,moving,registered,centerStick;
    final long[] starts=new long[3];
    long scrollAt,lastMotion;
    float ax,ay;
    final Runnable hold=this::hold,scroll=this::scroll,stick=this::stick;
    ReaderPad(NativeReader reader){
        host=reader;paper=host.paper;devices=reader.a.getSystemService(InputManager.class);
    }
    void resume(){
        if(devices!=null&&!registered){devices.registerInputDeviceListener(this,host.ui);registered=true;}
    }
    void pause(){
        cancel();
        if(registered){devices.unregisterInputDeviceListener(this);registered=false;}
    }
    @Override public void onInputDeviceAdded(int device){}
    @Override public void onInputDeviceChanged(int device){cancel();}
    @Override public void onInputDeviceRemoved(int device){cancel();}
    boolean enabled(){
        return !host.paused&&!host.disposed&&!host.showing&&host.sheet==null&&host.cropPanel==null&&
                !host.conflictOpen&&paper.frame!=null;
    }
    void cancel(){
        triggers=0;combined=held=false;host.ui.removeCallbacks(hold);
        stopMotion();
        paper.releaseHold();
    }
    void stopMotion(){
        if(paper.temporary&&(ax!=0||ay!=0))centerStick=true;
        driver=-1;vertical=0;ax=ay=0;moving=false;
        host.ui.removeCallbacks(scroll);host.ui.removeCallbacks(stick);
    }
    void hold(){
        if(triggers==0||!enabled())return;
        held=true;paper.startLens(paper.getWidth()/2f,paper.getHeight()/2f,false);
    }
    void trigger(int bit,boolean down,long time){
        if(down){
            if((triggers&bit)!=0)return;
            starts[bit]=time;
            if(triggers==0){
                combined=held=false;
                host.ui.postAtTime(hold,time+350);
            }else combined=true;
            triggers|=bit;
        }else if((triggers&bit)!=0){
            triggers&=~bit;
            if(triggers!=0){
                // If the earlier button was released before reaching the threshold,
                // the remaining button has its own 350 ms deadline.
                if(!held){
                    host.ui.removeCallbacks(hold);
                    host.ui.postAtTime(hold,starts[triggers]+350);
                }
                return;
            }
            host.ui.removeCallbacks(hold);
            boolean shortPress=!held&&!combined&&time-starts[bit]<350;
            paper.releaseHold();
            if(shortPress)zoom(bit==1?-1:1);
        }
    }
    void zoom(int direction){
        float z=paper.strip()?paper.targetZoom:paper.zoom;
        float[] steps={1,1.25f,1.5f,2,2.5f,3,4};
        float target=direction>0?4:1;
        if(direction>0){for(float v:steps)if(v>z+.001){target=v;break;}}
        else for(float v:steps)if(v<z-.001)target=v;
        paper.scale(target,paper.getWidth()/2f,paper.getHeight()/2f);
    }
    void scroll(){
        if(vertical==0||!enabled())return;
        long t=SystemClock.uptimeMillis();
        int ms=moving?(int)Math.min(50,t-scrollAt):16;
        scrollAt=t;moving=true;
        paper.pan(0,-vertical*paper.getHeight()*ms*.00094f);
        host.ui.postDelayed(scroll,16);
    }
    boolean key(KeyEvent e){
        int code=e.getKeyCode();boolean down=e.getAction()==ACTION_DOWN;
        if(!enabled())return false;
        if(e.isCanceled()){cancel();return false;}
        if(e.getRepeatCount()!=0&&down)return code>=KEYCODE_DPAD_UP&&code<=KEYCODE_DPAD_RIGHT||
                code>=KEYCODE_BUTTON_L1&&code<=KEYCODE_BUTTON_R2;
        switch(code){
            case KEYCODE_BUTTON_L2:case KEYCODE_BUTTON_R2:
                trigger(code==KEYCODE_BUTTON_L2?1:2,down,e.getEventTime());return true;
            case KEYCODE_DPAD_UP:case KEYCODE_DPAD_DOWN:
                int d=code==KEYCODE_DPAD_UP?-1:1;
                if(down){
                    host.ui.removeCallbacks(scroll);vertical=d;moving=false;
                    host.ui.postDelayed(scroll,260);
                }else if(vertical==d){
                    host.ui.removeCallbacks(scroll);vertical=0;
                    if(!moving)paper.pan(0,-d*paper.getHeight()*(paper.temporary?.10f:.85f));
                }
                return true;
            case KEYCODE_DPAD_LEFT:case KEYCODE_DPAD_RIGHT:
                if(down){
                    int step=code==KEYCODE_DPAD_RIGHT?1:-1;
                    if(paper.temporary)paper.pan(-step*paper.getWidth()*.1f,0);else host.physical(step);
                }
                return true;
            case KEYCODE_BUTTON_L1:case KEYCODE_BUTTON_R1:
                if(down&&!paper.temporary)host.turn(code==KEYCODE_BUTTON_R1?1:-1,false);
                return true;
            default:return false;
        }
    }
    boolean motion(MotionEvent e){
        if(!enabled()||!e.isFromSource(InputDevice.SOURCE_JOYSTICK)||e.getActionMasked()!=MotionEvent.ACTION_MOVE)return false;
        float lx=axis(e.getAxisValue(MotionEvent.AXIS_X)),ly=axis(e.getAxisValue(MotionEvent.AXIS_Y));
        float rx=axis(e.getAxisValue(MotionEvent.AXIS_Z)),ry=axis(e.getAxisValue(MotionEvent.AXIS_RZ));
        if(rx==0&&ry==0){rx=axis(e.getAxisValue(MotionEvent.AXIS_RX));ry=axis(e.getAxisValue(MotionEvent.AXIS_RY));}
        if(driver<0||(driver==0?lx==0&&ly==0:rx==0&&ry==0))
            driver=lx!=0||ly!=0?0:rx!=0||ry!=0?1:-1;
        ax=driver==1?rx:lx;ay=driver==1?ry:ly;
        host.ui.removeCallbacks(stick);
        if(ax==0&&ay==0)centerStick=false;
        if(centerStick&&!paper.temporary)return true;
        lastMotion=SystemClock.uptimeMillis();stick();
        return e.getAxisValue(MotionEvent.AXIS_HAT_X)==0&&e.getAxisValue(MotionEvent.AXIS_HAT_Y)==0;
    }
    float axis(float x){return Math.abs(x)<.16f?0:(float)clamp(x,-1,1);}
    void stick(){
        if(!enabled()||ax==0&&ay==0)return;
        long now=SystemClock.uptimeMillis();
        float step=Math.min(paper.getWidth(),paper.getHeight())*Math.max(10,Math.min(40,now-lastMotion))*.00074f;
        lastMotion=now;paper.pan(-ax*step,-ay*step);host.ui.postDelayed(stick,16);
    }
}
