package lab.ns2;

import android.app.*;
import android.graphics.*;
import android.text.InputType;
import android.view.*;
import android.widget.*;
import java.time.LocalDate;
import java.util.*;
import org.json.JSONObject;
import static lab.ns2.Reading.*;

/** Native, phone-owned controls. A time edit never enters the page-progress pipeline. */
final class TimePanel {
    private final Studio h;
    private TextView today;
    private Weekly chart;
    private long version=-1,lastUpdate;
    private int shown=30;
    String book="";
    static final int[] PAUSE={3,5,10,15,0};
    static final String[] MODES={"关闭","节省 · 16 MB","均衡 · 32 MB","流畅 · 64 MB","极致 · 96 MB"};
    TimePanel(Studio host){h=host;}
    static String duration(long sec){
        long m=sec/60;
        if(m<1)return sec+" 秒";
        return m<60?m+" 分钟":m/60+" 小时"+(m%60==0?"":" "+m%60+" 分");
    }
    static String device(String id){return id.equals("ns")?"NS2":"手机";}
    void open(String id){book=id;shown=30;h.go(id.isEmpty()?"time":"bookTime");}
    void reset(){today=null;chart=null;version=-1;}
    void tick(){
        if(today==null||h.lib.time.revision==version||System.currentTimeMillis()-lastUpdate<10000)return;
        showToday(h.lib.time.summary("",LocalDate.now()));
    }
    private void showToday(ReadingTime.Summary s){
        version=h.lib.time.revision;lastUpdate=System.currentTimeMillis();
        today.setText(h.a.getString(R.string.reading_streak,duration(s.today),s.streak));
        chart.values=s.recent;chart.invalidate();
    }
    void home(){
        LinearLayout card=h.tile(h.content),head=h.group(card,true,0);
        h.flex(h.line(head,"今日阅读",15,h.accent));
        h.link(head,"查看统计",()->open(""));
        today=h.label(card,"",18,h.fg,true);
        chart=new Weekly();card.addView(chart,ViewGroup.LayoutParams.MATCH_PARENT,h.dp(85));
        showToday(h.lib.time.summary("",LocalDate.now()));
    }
    final class Weekly extends View {
        int[] values=new int[7];
        final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
        Weekly(){super(h.a);setContentDescription("近七天阅读时长");}
        @Override protected void onDraw(Canvas c){
            int max=1;for(int n:values)max=Math.max(max,n);
            float cell=getWidth()/7f,bottom=getHeight()-h.dp(23),bar=Math.min(h.dp(22),cell*.48f);
            paint.setTextAlign(Paint.Align.CENTER);paint.setTextSize(h.dp(11));
            LocalDate day=LocalDate.now();
            for(int i=0;i<7;i++){
                float x=(i+.5f)*cell,y=bottom-Math.max(h.dp(3),(bottom-h.dp(20))*values[i]/max);
                paint.setColor(values[i]>0?h.accent:h.soft);
                c.drawRoundRect(x-bar/2,y,x+bar/2,bottom,h.dp(4),h.dp(4),paint);
                paint.setColor(h.muted);
                if(values[i]>0)c.drawText(values[i]<60?"<1分":values[i]/60+"分",x,y-h.dp(4),paint);
                c.drawText(i==6?"今天":day.minusDays(6-i).getDayOfMonth()+"日",x,bottom+h.dp(16),paint);
            }
        }
    }
    void panel(boolean single){
        String id=single?book:"";
        if(single&&h.book(id)==null){h.top("阅读统计");h.note(h.content,"原作品不可用");return;}
        LinearLayout head=h.top(single?"本书阅读统计":"阅读统计");
        h.link(head,"刷新",h::redraw);
        ReadingTime.Summary stats=h.lib.time.summary(id,LocalDate.now());
        LinearLayout box=h.tile(h.content);
        if(single)h.label(box,Studio.title(h.book(id)),18,h.accent,true);
        h.line(box,"今日阅读",14,h.muted);h.label(box,duration(stats.today),26,h.fg,true);
        h.note(box,"本周 "+duration(stats.week)+"　·　本月 "+duration(stats.month));
        Weekly weekly=new Weekly();weekly.values=stats.recent;box.addView(weekly,ViewGroup.LayoutParams.MATCH_PARENT,h.dp(100));
        h.line(box,"累计 "+duration(stats.total),18,h.fg);
        h.note(box,"共 "+stats.days+" 天　·　连续 "+stats.streak+" 天");
        h.note(box,"手机 "+duration(stats.phone)+"　·　NS2 "+duration(stats.ns));
        if(single&&stats.last!=null)h.note(box,"首次 "+stats.first+"　最近 "+stats.last);
        h.note(box,"两端同时阅读的时段只计一次。手动补录的时长另计。");
        h.action(box,"补录或修改时间",true,()->chooseBook(id));
        if(!single){
            h.setting(box,"无操作自动暂停",h.lib.time.pauseMinutes==0?"关闭":h.lib.time.pauseMinutes+" 分钟",()->{
                h.choose("无操作自动暂停",new String[]{"3 分钟","5 分钟","10 分钟","15 分钟","关闭"},i->{
                    h.lib.time.pauseMinutes=PAUSE[i];h.options.edit().putInt("pauseMinutes",PAUSE[i]).apply();h.redraw();
                });
            });
            if(!stats.ranking.isEmpty()){
                h.heading(h.content,"阅读时长排行");
                LinearLayout top=h.tile(h.content);
                List<String> ids=new ArrayList<>(stats.ranking.keySet());
                ids.sort((a,b)->Long.compare(stats.ranking.get(b),stats.ranking.get(a)));
                int n=0;
                for(String key:ids)if(h.book(key)!=null&&n<10){
                    h.setting(top,(++n)+"　"+Studio.title(h.book(key)),duration(stats.ranking.get(key)),()->open(key));
                }
            }
        }
        h.heading(h.content,"按日记录");
        List<ReadingTime.Row> rows=h.lib.time.entries(id);
        if(rows.isEmpty())h.note(h.content,"开始阅读后自动记录。旧版时长可以手动补录。");
        LinearLayout records=h.tile(h.content);
        int n=0;
        for(ReadingTime.Row r:rows){
            if(n++>=shown)break;
            JSONObject b=h.book(r.book);
            String name=b==null?"未关联的作品":Studio.title(b);
            String label=r.day+" · "+device(r.device)+(single?"":"\n"+name);
            String value=r.seconds()==0?"已删除 · 可恢复":duration(r.seconds())+(r.adjustment==0?"":" · 已调整");
            h.setting(records,label,value,()->edit(r.book,r.device,r.day));
        }
        if(rows.size()>shown)h.link(records,"显示更多",()->{shown+=30;h.redraw();});
    }
    private void chooseBook(String id){
        if(!id.isEmpty()){date(id);return;}
        ArrayList<JSONObject> list=new ArrayList<>();List<String> titles=new ArrayList<>();
        for(JSONObject b:h.sorted(2))if(!b.optBoolean("novel")){list.add(b);titles.add(Studio.title(b));}
        if(list.isEmpty()){h.toast("请先添加漫画");return;}
        h.choose("选择漫画",titles.toArray(new String[0]),i->date(Studio.id(list.get(i))));
    }
    private void date(String id){
        LocalDate today=LocalDate.now();
        DatePickerDialog dialog=new DatePickerDialog(h.a,(picker,y,m,d)->h.choose("阅读设备",new String[]{"手机","NS2"},
                i->edit(id,i==0?"phone":"ns",LocalDate.of(y,m+1,d))),today.getYear(),today.getMonthValue()-1,today.getDayOfMonth());
        dialog.getDatePicker().setMaxDate(System.currentTimeMillis());dialog.show();
    }
    private void edit(String id,String target,LocalDate day){
        JSONObject b=h.book(id);
        if(b==null){h.toast("请先关联原作品");return;}
        int value=0,automatic=0;
        for(ReadingTime.Row r:h.lib.time.entries(id))if(day.equals(r.day)&&target.equals(r.device)){
            value=r.seconds();automatic=r.automatic();break;
        }
        final int original=value;
        String title=day+" · "+device(target);
        LinearLayout box=h.group(null,false,0);h.padding(box,20,8);
        h.label(box,Studio.title(b),16,h.fg,true);
        h.note(box,"自动记录 "+duration(automatic)+"　当前 "+duration(value));
        RadioGroup modes=new RadioGroup(h.a);modes.setOrientation(LinearLayout.HORIZONTAL);box.addView(modes);
        for(String label:new String[]{"设为","增加","扣除"}){
            RadioButton choice=new RadioButton(h.a);choice.setText(label);choice.setTextColor(h.fg);choice.setId(View.generateViewId());
            modes.addView(choice,new RadioGroup.LayoutParams(0,h.dp(48),1));
        }
        modes.check(modes.getChildAt(0).getId());
        LinearLayout row=h.group(box,true,0);EditText hours=field(row,"小时"),minutes=field(row,"分钟");
        hours.setText(String.valueOf(value/3600));minutes.setText(String.valueOf(value/60%60));
        modes.setOnCheckedChangeListener((g,k)->{
            boolean absolute=k==g.getChildAt(0).getId();
            hours.setText(absolute?String.valueOf(original/3600):"0");minutes.setText(absolute?String.valueOf(original/60%60):"0");
        });
        h.link(box,"删除本条记录",()->h.confirm("删除此日记录？","自动记录可通过恢复操作找回。","删除",()->{
            if(editor!=null)editor.dismiss();save(id,target,day,0);
        }));
        AlertDialog dialog=h.dialog(title).setView(box).setPositiveButton("保存",null)
                .setNeutralButton("恢复自动记录",(d,k)->save(id,target,day,-1)).create();
        editor=dialog;dialog.setOnDismissListener(d->{if(editor==d)editor=null;});dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            try{
                int hh=Integer.parseInt(hours.getText().toString()),mm=Integer.parseInt(minutes.getText().toString());
                if(hh<0||hh>24||mm<0||mm>59)throw new NumberFormatException();
                int n=hh*3600+mm*60,mode=modes.indexOfChild(modes.findViewById(modes.getCheckedRadioButtonId()));
                int total=mode==0?n:mode==1?original+n:original-n;
                if(total<0||total>ReadingTime.DAY)throw new NumberFormatException();
                dialog.dismiss();
                // An unchanged minute field should not truncate recorded seconds.
                if(mode==0&&total==original-original%60)return;
                if(total!=original)save(id,target,day,total);
            }catch(NumberFormatException e){h.toast("分钟请填 0～59，总时长不能超过 24 小时或小于 0");}
        });
    }
    private AlertDialog editor;
    private EditText field(LinearLayout row,String label){
        EditText edit=new EditText(h.a);edit.setInputType(InputType.TYPE_CLASS_NUMBER);
        edit.setTextColor(h.fg);edit.setContentDescription(label);row.addView(edit,new LinearLayout.LayoutParams(0,h.dp(56),1));
        h.label(row,label,15,h.muted,false);return edit;
    }
    private void save(String id,String device,LocalDate day,int seconds){
        h.store.submit(()->h.lib.editTime(id,device,day,seconds),err->{
            if(!h.live())return;
            if(err.isEmpty()){h.toast("阅读时间已更新");if(h.page.equals("time")||h.page.equals("bookTime"))h.redraw();}else h.toast(err);
        });
    }
}
