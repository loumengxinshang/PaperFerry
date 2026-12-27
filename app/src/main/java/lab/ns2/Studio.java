package lab.ns2;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.net.Uri;
import android.os.*;
import android.text.*;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.*;
import org.json.*;
import static lab.ns2.Records.obj;
import static lab.ns2.Reading.*;
import static java.nio.charset.StandardCharsets.UTF_8;

/** The four everyday destinations. */
final class Studio extends Ui {
    final MainActivity main;
    final TimePanel times=new TimePanel(this);
    final AboutPage about=new AboutPage(this);
    final SharedPreferences options;
    final LinearLayout root,content,bar;
    final ScrollView scroll;
    final ArrayList<JSONObject> books=new ArrayList<>();
    final LinkedHashSet<String> selected=new LinkedHashSet<>();
    final ArrayDeque<String> trail=new ArrayDeque<>();
    final ArrayDeque<Integer> offsets=new ArrayDeque<>();
    final String[] tabs={"我的书房","书库","服务","设置"};
    String page="home",focus="",category="全部",search="",group="",importMode=Catalog.AUTO;
    String preferenceTarget="phone",preferenceBook="";
    boolean list,loading,ready,first=true,batch;
    int sort,filter,restoreY,layoutVersion;
    Library lib;
    long seen=-1,structure=-1;
    final Map<String,Integer> tabPositions=new HashMap<>(),railPositions=new HashMap<>();
    final Map<String,HorizontalScrollView> rails=new HashMap<>();
    final Map<String,TextView> progressText=new HashMap<>();
    ProgressBar heroProgress;
    TextView volumeProgress;

    boolean refreshPoint(JSONObject point){
        JSONObject b=book(point.optString("book"));
        if(b==null||!last(b).optString("vol").equals(point.optString("vol")))return false;
        if(page.equals("library")&&b.optBoolean("finished")!=point.optBoolean("end")&&filter!=0)return false;
        // Merge into phone-owned copies. Click listeners may still refer to these objects.
        merge(last(b),point);put(b,"rev",point.optLong("rev"));
        JSONObject ed=find(rows(array(b,"editions")),point.optString("edition"));
        if(ed==null)return false;
        JSONObject v=find(rows(array(ed,"volumes")),point.optString("vol"));
        if(v==null)return false;
        merge(object(v,"pos"),point);
        put(b,"finished",point.optBoolean("end")&&array(ed,"volumes").optJSONObject(array(ed,"volumes").length()-1)==v);
        TextView text=progressText.get(id(b));
        if(text!=null&&!description(point).contentEquals(text.getText()))text.setText(description(point));
        if(heroProgress!=null&&text!=null)heroProgress.setProgress(percentage(point));
        if(volumeProgress!=null&&id(v).equals(volumeProgress.getTag()))
            volumeProgress.setText(point.has("offset")?place(point):a.getString(R.string.volume_progress,v.optString("caption"),place(point),percentage(point)));
        return true;
    }
    TextView scanState;
    LinearLayout results;
    Services services;
    private android.animation.ValueAnimator moving;
    private Art destination;
    Studio(MainActivity activity,Bundle state){
        super(activity);main=activity;options=activity.prefs;
        root=group(null,false,0);scroll=new Pull(activity);
        root.addView(scroll,new LinearLayout.LayoutParams(F,0,1));
        content=group(null,false,0);scroll.addView(content);scroll.setVerticalScrollBarEnabled(false);
        bar=group(root,true,0);bar.setElevation(dp(5));
        list=options.getBoolean("list",false);sort=options.getInt("sort",0);
        if(state!=null){
            page=state.getString("screen","home");focus=state.getString("focus","");
            category=state.getString("category","全部");search=state.getString("search","");filter=state.getInt("filter",0);
            group=state.getString("bookGroup","");importMode=state.getString("importMode",Catalog.AUTO);
            preferenceBook=state.getString("prefBook","");preferenceTarget=state.getString("prefDevice","phone");
            restoreY=state.getInt("scroll",0);times.book=state.getString("statsBook","");
            ArrayList<String> old=state.getStringArrayList("trail");
            if(old!=null)trail.addAll(old);
            ArrayList<Integer> points=state.getIntegerArrayList("offsets");
            if(points!=null)offsets.addAll(points);
        }
        services=new Services(this);
        if(page.equals("guide"))services.wizard.restore(state);
        mount();reload();
    }
    void save(Bundle b){
        if(page.equals("guide"))services.wizard.save(b);
        b.putString("statsBook",times.book);
        b.putString("screen",page);b.putString("focus",focus);b.putString("category",category);b.putString("search",search);
        b.putString("bookGroup",group);b.putInt("filter",filter);b.putString("importMode",importMode);
        b.putString("prefBook",preferenceBook);b.putString("prefDevice",preferenceTarget);
        b.putInt("scroll",scroll.getScrollY());b.putStringArrayList("trail",new ArrayList<>(trail));
        b.putIntegerArrayList("offsets",new ArrayList<>(offsets));
    }
    final class Pull extends ScrollView {
        float start;
        Pull(Context context){super(context);}
        @Override public boolean dispatchTouchEvent(MotionEvent e){
            if(e.getActionMasked()==MotionEvent.ACTION_DOWN)start=getScrollY()==0?e.getY():-1;
            if(e.getActionMasked()==MotionEvent.ACTION_UP&&start>=0&&e.getY()-start>dp(96)
                    &&(page.equals("library")||page.equals("sources")))scan(null,false);
            return super.dispatchTouchEvent(e);
        }
    }
    void mount(){
        main.setContentView(root);bars(root);draw(false,ready?scroll.getScrollY():restoreY);
    }
    void resume(){
        services.wizard.resume();
        if(ready&&seen!=lib.phoneGeneration)reload();
        recoverCovers();
    }
    private final ViewTreeObserver.OnPreDrawListener restoreArt=new ViewTreeObserver.OnPreDrawListener(){
        @Override public boolean onPreDraw(){
            content.getViewTreeObserver().removeOnPreDrawListener(this);
            if(ready&&live()&&content.isShown()&&content.getWindowVisibility()==View.VISIBLE){
                store.log.detail("cache","coverRestore","width",content.getWidth(),"height",content.getHeight());
                checkArt(content,true);
            }
            return true;
        }
    };
    void recoverCovers(){
        if(!ready||!live())return;
        ViewTreeObserver tree=content.getViewTreeObserver();
        tree.removeOnPreDrawListener(restoreArt);
        tree.addOnPreDrawListener(restoreArt);
        content.postInvalidateOnAnimation();
    }
    void checkArt(View node,boolean wake){
        if(node instanceof Art){
            Art cover=(Art)node;
            if(wake&&cover.visibleNow()){
                cover.wake();
                // Fill a missing image synchronously from memory before this frame.
                if(!cover.hasPicture())cover.check();
            }else if(!cover.hasPicture())cover.check();
        }else if(node instanceof ViewGroup){
            ViewGroup group=(ViewGroup)node;
            for(int i=0;i<group.getChildCount();i++)checkArt(group.getChildAt(i),wake);
        }
    }
    void tick(){
        if(!ready||!live())return;
        if(scanState!=null&&!store.status.contentEquals(scanState.getText()))scanState.setText(store.status);
        services.tick();times.tick();
        if(!loading&&content.isShown())checkArt(content,false);
        if(!loading&&lib.phoneGeneration!=seen&&!store.scanning.get()&&!batch&&
                Arrays.asList("home","library","history","detail","marks").contains(page)
                &&!(main.getCurrentFocus() instanceof EditText))reload();
    }
    void reload(){
        if(loading)return;loading=true;
        store.io.execute(()->{
            try{
                Library db=store.await();
                long stamp,shape;JSONObject point;
                synchronized(db){
                    stamp=db.phoneGeneration;shape=db.phoneStructure();
                    point=ready&&structure==shape&&seen!=stamp?copy(db.currentPoint()):null;
                }
                if(point!=null&&point.length()>0){
                    ui.post(()->{
                        if(!live())return;
                        loading=false;
                        if(refreshPoint(point))seen=stamp;
                        else{structure=-1;reload();}
                    });
                    return;
                }
                // Detach the view model from the library's immutable committed JSON.
                JSONArray rows=array(copy(db.view(true)),"books");
                ui.post(()->{
                    if(!live())return;
                    lib=db;seen=stamp;structure=shape;loading=false;ready=true;
                    books.clear();for(int i=0;i<rows.length();i++)books.add(rows.optJSONObject(i));
                    draw(false,first?restoreY:scroll.getScrollY());
                    if(first){
                        first=false;
                        if(store.checked.compareAndSet(false,true)){
                            if(!lib.index.sources.isEmpty())scan(null,false);
                            if(options.getBoolean("autoStart",false)&&LabService.server==null&&LabService.userStops==0)services.start(true);
                        }
                    }
                });
            }catch(Exception e){ui.post(()->{loading=false;toast(PhoneStore.error(e));});}
        });
    }
    void mutate(PhoneStore.Work action,Runnable success){
        store.submit(action,err->{
            if(!live())return;
            if(!err.isEmpty()){toast(err);return;}
            if(success!=null)success.run();
            reload();
        });
    }
    void change(String id,String field,Object value){mutate(()->lib.change(id,field,value),null);}
    void go(String to){
        if(!page.equals(to)){trail.push(page);offsets.push(scroll.getScrollY());}
        page=to;draw(true,0);
    }
    void tab(String to){
        String old=trail.isEmpty()?page:trail.peekLast();
        tabPositions.put(old,offsets.isEmpty()?scroll.getScrollY():offsets.peekLast());
        int y=page.equals(to)?0:tabPositions.getOrDefault(to,0);
        trail.clear();offsets.clear();batch=false;selected.clear();page=to;draw(true,y);
    }
    boolean back(){
        if(page.equals("guide")&&services.wizard.back())return true;
        if(batch){batch=false;selected.clear();draw(false,scroll.getScrollY());return true;}
        if(!trail.isEmpty()){
            Art origin=page.equals("detail")?destination:null;
            String next=trail.pop();int previousY=offsets.isEmpty()?0:offsets.pop();
            morph(origin,()->{page=next;draw(true,previousY);});return true;
        }
        if(!page.equals("home")){tab("home");return true;}
        return false;
    }
    void redraw(){draw(false,scroll.getScrollY());}
    LinearLayout top(String title){
        LinearLayout row=group(content,true,12);
        if(!trail.isEmpty())iconButton(row,"back","返回",this::back);
        if(trail.isEmpty() && "我的书房".equals(title)){
            ImageView brand=new ImageView(main);
            brand.setImageResource(R.drawable.pf_brand);
            brand.setContentDescription(main.getString(R.string.app_name));
            row.addView(brand,dp(35),dp(35));
            space(row,10,0);
        }
        TextView heading=label(row,title,trail.isEmpty()?28:21,fg,true);heading.setMinHeight(dp(44));
        heading.setGravity(Gravity.CENTER_VERTICAL);flex(heading);return row;
    }
    void draw(boolean transition,int y){
        progressText.clear();heroProgress=null;volumeProgress=null;times.reset();
        if(!live())return;
        theme();bars(root);root.setBackgroundColor(bg);bar.setBackgroundColor(nav);bar.setElevation(dp(5));
        if(!page.equals("about"))about.dismiss();
        services.clear();scanState=null;results=null;destination=null;
        int side=Math.max(18,(width()-760)/2);
        content.setPadding(dp(side),dp(15),dp(side),dp(30));
        for(Map.Entry<String,HorizontalScrollView> row:rails.entrySet())
            railPositions.put(row.getKey(),row.getValue().getScrollX());
        rails.clear();
        content.removeAllViews();bar.removeAllViews();padding(bar,6,5);
        if(!ready){
            top("我的书房");note(content,"正在打开本机书库…");return;
        }
        String section=trail.isEmpty()?page:trail.peekLast();
        String[] destinations={"home","library","service","settings"};
        for(int i=0;!page.equals("guide")&&i<destinations.length;i++){
            String to=destinations[i];boolean active=to.equals(section);
            LinearLayout button=group(bar,false,0);flex(button);button.setGravity(Gravity.CENTER);padding(button,4,5);
            int color=active?accent:muted;
            icon(button,new String[]{"home","books","service","settings"}[i],23,color);space(button,0,4);
            label(button,i==0?"首页":tabs[i],12,color,active).setGravity(Gravity.CENTER);
            if(active)button.setBackground(round(tint,16));
            click(button,()->tab(to));
        }
        switch(page){
            case "library":library();break;
            case "detail":detail();break;
            case "sources":sources();break;
            case "history":case "added":history();break;
            case "marks":bookmarks("");break;
            case "bookmarks":bookmarks(focus);break;
            case "service":services.panel();break;
            case "remote":services.remote();break;
            case "guide":services.wizard.show();break;
            case "settings":settings();break;
            case "about":about.show();break;
            case "time":times.panel(false);break;
            case "bookTime":times.panel(true);break;
            case "preferences":preferences();break;
            case "data":data();break;
            case "logs":logs();break;
            default:home();
        }
        if(transition)animate(content);
        // Restoring before layout clamps offsets to an empty child. Wait for
        // the first traversal and reuse decoded covers before that frame paints.
        int version=++layoutVersion;
        root.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener(){
            @Override public boolean onPreDraw(){
                root.getViewTreeObserver().removeOnPreDrawListener(this);
                if(version!=layoutVersion||!live())return true;
                scroll.scrollTo(0,y);
                for(Map.Entry<String,HorizontalScrollView> row:rails.entrySet())
                    row.getValue().scrollTo(railPositions.getOrDefault(row.getKey(),0),0);
                if(page.equals("home"))checkArt(content,false);
                return true;
            }
        });
    }
    static List<JSONObject> rows(JSONArray array){
        List<JSONObject> list=new ArrayList<>();for(int i=0;i<array.length();i++)list.add(array.optJSONObject(i));return list;
    }
    static JSONObject find(List<JSONObject> items,String id){
        for(JSONObject item:items)if(item.optString("id").equals(id))return item;return null;
    }
    JSONObject book(String id){return find(books,id);}
    static String id(JSONObject row){return row.optString("id");}
    static String title(JSONObject book){return book.optString("title");}
    static JSONObject last(JSONObject b){return object(b,"last");}
    static String place(JSONObject last){
        if(last.has("offset"))return "第 "+last.optInt("page")+" / "+last.optInt("total")+" 章 · "+last.optInt("percent")+"%";
        return last.length()==0?"尚未阅读":last.optInt("page")+" / "+last.optInt("total")+" 页";
    }
    String description(JSONObject point){
        Catalog.Volume v=lib.index.volumes.get(point.optString("vol"));
        if(v!=null&&v.edition.book.novel)return v.edition.name+" · "+place(point);
        return (v==null?"原卷待定位":point.optBoolean("missing")?"原图待定位":v.edition.name+" · "+v.caption())+" · "+place(point);
    }
    List<JSONObject> sorted(int mode){
        List<JSONObject> ordered=new ArrayList<>(books);
        if(mode==1)ordered.sort((left,right)->Long.compare(right.optLong("added"),left.optLong("added")));
        if(mode==2)ordered.sort((left,right)->Long.compare(last(right).optLong("rev"),last(left).optLong("rev")));
        return ordered;
    }
    List<JSONObject> recent(){
        List<JSONObject> out=sorted(2);out.removeIf(b->!last(b).has("vol"));return out;
    }
    void empty(LinearLayout box,String text){
        LinearLayout card=tile(box);card.setGravity(Gravity.CENTER);padding(card,18,30);
        icon(card,"books",60,accent);space(card,0,17);
        label(card,text,18,fg,true).setGravity(Gravity.CENTER);
        note(card,"选一个书籍文件夹，纸渡会自动整理作品和卷册。原书留在原处。").setGravity(Gravity.CENTER);
        space(card,0,12);action(card,"导入文件夹",true,this::importFolder);
    }
    void home(){
        iconButton(top("我的书房"),"add","导入文件夹",this::importFolder);
        List<JSONObject> latest=recent();
        if(!latest.isEmpty()&&options.getBoolean("hero",true)){
            JSONObject b=latest.get(0),p=last(b);
            LinearLayout hero=group(content,true,14);padding(hero,15,16);hero.setBackground(wash(tint,card,22));
            int w=Math.min(width()/3,154);
            Art art=cover(hero,p.optString("vol"),1,title(b),w,(int)(w*1.44),color->{
                hero.setBackground(wash(mix(tint,color,.33f),mix(card,color,.18f),22));
                root.setBackground(wash(mix(bg,color,.19f),bg,0));
            });
            space(hero,16,0);
            LinearLayout info=group(hero,false,0);flex(info);
            line(info,"继续阅读",13,accent);space(info,0,7);
            TextView t=label(info,title(b),21,fg,true);t.setMaxLines(2);t.setEllipsize(TextUtils.TruncateAt.END);
            progressText.put(id(b),note(info,description(p)));
            ProgressBar progress=new ProgressBar(a,null,android.R.attr.progressBarStyleHorizontal);
            progress.setProgressTintList(android.content.res.ColorStateList.valueOf(accent));
            heroProgress=progress;progress.setProgress(percentage(p));info.addView(progress,params(F,dp(6),8));
            action(info,"手机续读",true,()->read(lib.last(id(b))));click(art,()->open(b));click(t,()->open(b));
        }
        if(!books.isEmpty()&&options.getBoolean("timeCard",true))times.home();
        services.compact();
        if(!lib.warning.isEmpty())note(content,lib.warning);
        if(books.isEmpty())empty(content,"让第一本书上架");
        if(options.getBoolean("recent",true)&&!latest.isEmpty())rail("最近阅读",latest,true);
        if(options.getBoolean("added",true)&&!books.isEmpty())rail("最近添加",sorted(1),false);
        heading(content,"快捷操作");
        pair(content,"管理书库",()->go("sources"),"遥控 NS2",()->go("remote"));
    }
    int percentage(JSONObject p){if(p.has("offset"))return p.optInt("percent");return (int)Math.min(100,Math.round(100.0*p.optInt("page")/Math.max(1,p.optInt("total"))));}
    void rail(String title,List<JSONObject> items,boolean recent){
        LinearLayout head=group(content,true,4);
        flex(heading(head,title));link(head,"查看全部",()->go(recent?"history":"added"));
        HorizontalScrollView sc=new HorizontalScrollView(a);sc.setHorizontalScrollBarEnabled(false);
        rails.put(title,sc);
        content.addView(sc,params(F,W,14));LinearLayout row=group(null,true,0);sc.addView(row);
        int w=Math.max(100,Math.min(143,(width()-54)/3));
        for(JSONObject b:items.subList(0,Math.min(12,items.size()))){
            LinearLayout slot=group(row,false,0);slot.setLayoutParams(new LinearLayout.LayoutParams(dp(w),W));
            cover(slot,recent?last(b).optString("vol"):b.optString("cover"),1,title(b),w,(int)(1.45*w),null);
            space(slot,0,7);line(slot,title(b),14,fg);click(slot,()->open(b));space(row,13,0);
        }
    }
    Art findArt(View node,String volume){
        if(node instanceof Art){
            Art art=(Art)node;
            if(art.volume.equals(volume)&&art.isShown()&&art.getGlobalVisibleRect(art.visible))return art;
        }
        if(node instanceof ViewGroup){
            ViewGroup group=(ViewGroup)node;
            for(int i=0;i<group.getChildCount();i++){
                Art art=findArt(group.getChildAt(i),volume);if(art!=null)return art;
            }
        }
        return null;
    }
    /** Carry only the currently visible drawable until the destination's first layout. */
    void morph(Art origin,Runnable change){
        if(moving!=null)moving.cancel();
        if(!motion||origin==null||origin.getDrawable()==null||!origin.isAttachedToWindow()){change.run();return;}
        android.graphics.drawable.Drawable source=origin.getDrawable();
        int[] before=new int[2],offset=new int[2];
        root.getLocationInWindow(offset);origin.getLocationInWindow(before);
        int x=before[0]-offset[0],y=before[1]-offset[1],w=origin.getWidth(),h=origin.getHeight();
        String id=origin.volume;
        ImageView copy=new ImageView(a);copy.setScaleType(ImageView.ScaleType.FIT_CENTER);
        copy.setImageDrawable(source.getConstantState()==null?source:source.getConstantState().newDrawable());
        copy.layout(x,y,x+w,y+h);
        change.run();
        root.getOverlay().add(copy);
        String screen=page;
        root.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener(){
            @Override public boolean onPreDraw(){
                root.getViewTreeObserver().removeOnPreDrawListener(this);
                move();return true;
            }
            void move(){
            if(!live()||!screen.equals(page)){root.getOverlay().remove(copy);return;}
            Art to=findArt(content,id);
            if(to==null){root.getOverlay().remove(copy);return;}
            int[] pos=new int[2];to.getLocationInWindow(pos);
            int tx=pos[0]-offset[0],ty=pos[1]-offset[1];
            int dw=to.getWidth()-w,dh=to.getHeight()-h;
            android.animation.ValueAnimator animation=android.animation.ValueAnimator.ofFloat(0,1);
            moving=animation;animation.setDuration(275);animation.setInterpolator(new android.view.animation.DecelerateInterpolator());
            animation.addUpdateListener(anim->{
                float k=(float)anim.getAnimatedValue();
                int left=x+Math.round((tx-x)*k),top=y+Math.round((ty-y)*k);
                copy.layout(left,top,left+w+Math.round(dw*k),top+h+Math.round(dh*k));
                copy.setAlpha(1-Math.max(0,(k-.86f)/.14f));
            });
            animation.addListener(new android.animation.AnimatorListenerAdapter(){
                @Override public void onAnimationEnd(android.animation.Animator animator){
                    root.getOverlay().remove(copy);copy.setImageDrawable(null);
                    if(moving==animation)moving=null;
                }
            });
            animation.start();
            }
        });
    }
    void open(JSONObject b){focus=id(b);morph(findArt(content,b.optString("cover")),()->go("detail"));}
    void read(JSONObject point){
        Catalog.Volume v=lib.index.volumes.get(point.optString("vol"));
        if(v==null||!v.available()){toast("原卷不可用，请重新授权或定位");go("sources");return;}
        if(v.edition.book.novel){
            a.startActivity(new Intent(a,NovelActivity.class).putExtra("vol",v.id).putExtra("begin",point.optBoolean("begin")));
            return;
        }
        if(v.ordinal(point.optString("image"),1)<1){toast("原图片已移走，请重新定位");go("sources");return;}
        Intent intent=new Intent(a,ReaderActivity.class).putExtra("vol",v.id).putExtra("page",point.optInt("page"))
                .putExtra("y",point.optDouble("y",0)).putExtra("image",point.optString("image"))
                .putExtra("base",lib.revision(v.edition.book.id));
        a.startActivity(intent);
    }
    void history(){
        boolean read=page.equals("history");
        LinearLayout title=top(read?"阅读记录":"最近添加");
        if(read&&!recent().isEmpty())link(title,"清空",()->confirm("清空阅读记录","清除继续阅读、历史列表和位置保险，各卷进度与书签保留。","清空",()->{
            List<String> ids=new ArrayList<>();for(JSONObject b:recent())ids.add(id(b));
            mutate(()->lib.change(ids,"history",true),null);
        }));
        List<JSONObject> items=read?recent():sorted(1);
        if(items.isEmpty())note(content,"暂无记录");
        for(JSONObject b:items){
            LinearLayout row=group(tile(content),true,0);
            cover(row,read?last(b).optString("vol"):b.optString("cover"),1,title(b),62,87,null);
            space(row,13,0);LinearLayout info=group(row,false,0);flex(info);
            line(info,title(b),17,fg);if(read)progressText.put(id(b),note(info,description(last(b))));else note(info,b.optString("original"));
            click(info,()->{if(read)read(last(b));else open(b);});
            if(read)link(row,"移除",()->confirm("移除这本书的阅读记录？","同时清除位置保险，各卷进度与书签保留。","移除",
                    ()->change(id(b),"history",true)));
            else click(row,()->open(b));
        }
    }

    void library(){
        LinearLayout heading=top("书库");
        iconButton(heading,"folder","书库管理",()->go("sources"));
        iconButton(heading,list?"grid":"list",list?"切换网格":"切换列表",()->{
            list=!list;options.edit().putBoolean("list",list).apply();redraw();
        });
        int comics=0,txt=0,vols=0;
        for(JSONObject b:books){
            if(b.optBoolean("novel"))txt++;else{
                comics++;
                for(JSONObject ed:rows(array(b,"editions")))vols+=array(ed,"volumes").length();
            }
        }
        TextView stats=note(content,comics+" 部漫画   ·   "+vols+" 卷   ·   "+txt+" 本小说");
        stats.setPadding(0,0,0,dp(11));
        LinearLayout field=group(content,true,10);field.setBackground(round(soft,15));padding(field,13,0);
        icon(field,"search",19,muted);
        EditText q=new EditText(a);q.setSingleLine();q.setHint("搜索作品名称");q.setHintTextColor(muted);
        q.setBackground(null);q.setTextColor(fg);q.setTextSize(15);padding(q,10,12);q.setText(search);
        field.addView(q,new LinearLayout.LayoutParams(0,dp(48),1));
        link(field,"清除",()->q.setText(""));
        LinearLayout cats=group(content,true,3);
        for(String name:new String[]{"全部","漫画","小说","收藏"}){
            TextView t=link(cats,name,()->{category=name;redraw();});flex(t);
            if(category.equals(name))t.setBackground(round(tint,12));else t.setTextColor(muted);
        }
        if(category.equals("小说")&&!batch){
            LinearLayout shortcuts=group(content,true,4);
            flex(link(shortcuts,"导入小说文件夹",this::importNovels));
            flex(link(shortcuts,"打开小说文件",this::openNovelFile));
        }
        String[] orders={"书名","添加时间","阅读时间"},filters={"全部状态","阅读中","未读","已读完"};
        LinearLayout tools=group(content,true,8);
        link(tools,orders[sort],()->choose("排序",orders,n->{sort=n;options.edit().putInt("sort",n).apply();redraw();}));
        link(tools,filters[filter],()->choose("筛选",filters,n->{filter=n;redraw();}));
        TextView g=link(tools,group.isEmpty()?"全部书单":group,()->{
            List<String> names=groups();names.add(0,"全部书单");
            choose("自定义书单",names.toArray(new String[0]),n->{group=n==0?"":names.get(n);redraw();});
        });
        g.setSingleLine();g.setEllipsize(TextUtils.TruncateAt.END);flex(g);
        link(tools,batch?"取消":"批量",()->{batch=!batch;selected.clear();redraw();});
        results=group(content,false,0);
        q.addTextChangedListener(new TextWatcher(){
            public void beforeTextChanged(CharSequence s,int i,int c,int d){}
            public void afterTextChanged(Editable e){}
            public void onTextChanged(CharSequence s,int i,int c,int d){
                if(page.equals("library")){search=s.toString();displayBooks();}
            }
        });
        displayBooks();
    }
    List<String> groups(){
        Set<String> names=new TreeSet<>(Catalog::natural);for(JSONObject b:books)if(!b.optString("group").isEmpty())names.add(b.optString("group"));
        return new ArrayList<>(names);
    }
    boolean include(JSONObject b){
        if(!search.trim().isEmpty()&&!title(b).toLowerCase(Locale.ROOT).contains(search.trim().toLowerCase(Locale.ROOT)))return false;
        if(!group.isEmpty()&&!group.equals(b.optString("group")))return false;
        if(category.equals("小说")&&!b.optBoolean("novel")||category.equals("漫画")&&b.optBoolean("novel")
                ||category.equals("收藏")&&!b.optBoolean("favorite"))return false;
        boolean read=last(b).length()>0,done=b.optBoolean("finished");
        return filter==0||filter==1&&read&&!done||filter==2&&!read||filter==3&&done;
    }
    void displayBooks(){
        progressText.clear();
        if(results==null)return;
        results.removeAllViews();
        List<JSONObject> visible=sorted(sort);visible.removeIf(b->!include(b));
        if(batch){
            LinearLayout row=group(results,true,6);
            link(row,"全选",()->{for(JSONObject b:visible)selected.add(id(b));displayBooks();});
            action(row,"管理所选 · "+selected.size(),true,()->{
                if(selected.isEmpty()){toast("请先选择作品");return;}
                List<String> ids=new ArrayList<>(selected);
                choose("管理 "+ids.size()+" 本",new String[]{"加入收藏","取消收藏","加入书单或移出","移出书架"},n->{
                    if(n==2)setGroup(ids);
                    else if(n==3)unlink(ids);else bulk(ids,"favorite",n==0);
                });
            });
        }
        if(books.isEmpty()){empty(results,"还没有藏书");return;}
        if(visible.isEmpty()){note(results,"暂无匹配作品，可清除搜索或切换筛选条件。");return;}
        int columns=list?1:width()>620?5:3;
        int w=(Math.min(width()-36,760)-(columns-1)*14)/columns;
        LinearLayout line=null;
        for(int i=0;i<visible.size();i++){
            JSONObject b=visible.get(i);
            if(i%columns==0)line=group(results,true,list?9:17);else space(line,14,0);
            LinearLayout cell=group(line,list,0);flex(cell);
            if(list){padding(cell,9,8);cell.setBackground(round(card,14));}
            boolean chosen=batch&&selected.contains(id(b));
            cover(cell,b.optString("cover"),1,title(b),list?58:0,list?82:(int)(w*1.43),null);
            space(cell,list?13:0,list?0:7);
            LinearLayout info=group(cell,false,0);if(list)flex(info);
            TextView label=line(info,(chosen?"✓  ":"")+title(b),list?16:14,chosen?accent:fg);
            if(chosen){label.setBackground(round(tint,9));padding(label,4,3);}
            if(list)progressText.put(id(b),note(info,last(b).length()>0?description(last(b)):"未读"));
            click(cell,()->{
                if(!batch){open(b);return;}
                if(!selected.remove(id(b)))selected.add(id(b));displayBooks();
            });
            cell.setOnLongClickListener(v->{batch=true;selected.add(id(b));redraw();return true;});
        }
        if(line!=null&&visible.size()%columns!=0)for(int i=visible.size()%columns;i<columns;i++){space(line,14,0);flex(group(line,false,0));}
        scanState=note(results,store.status+"\n下拉可检查新增作品和卷册");
    }
    void bulk(List<String> ids,String field,Object value){
        mutate(()->lib.change(ids,field,value),()->{selected.clear();batch=false;if(field.equals("removed")&&page.equals("detail"))back();});
    }
    void setGroup(List<String> ids){
        List<String> names=groups();names.add(0,"移出当前书单");names.add(0,"新建书单");
        choose("加入书单",names.toArray(new String[0]),n->{
            if(n==0)input("新建书单","最多 60 字","",false,s->bulk(ids,"group",s));
            else bulk(ids,"group",n==1?"":names.get(n));
        });
    }
    void unlink(List<String> ids){
        confirm(ids.size()==1?"移出书架？":"将 "+ids.size()+" 本作品移出书架？","保留原文件、阅读进度、书签和阅读时间。可在书库管理中恢复。","移出书架",()->bulk(ids,"removed",true));
    }
    void detail(){
        JSONObject b=book(focus);
        if(b==null){top("作品详情");note(content,"作品已移除或来源不可用");action(content,"管理来源",true,()->go("sources"));return;}
        String id=id(b);
        LinearLayout head=top("作品详情");
        link(head,b.optBoolean("favorite")?"已收藏":"收藏",()->change(id,"favorite",!b.optBoolean("favorite")));
        List<JSONObject> editions=rows(array(b,"editions"));JSONObject picked=find(editions,b.optString("picked"));
        boolean lost=picked==null;
        if(lost)picked=editions.get(0);
        JSONObject ed=picked;
        List<JSONObject> vols=rows(array(ed,"volumes"));
        JSONObject loc=find(vols,ed.optString("resume"));if(loc==null)loc=vols.get(0);
        JSONObject current=loc,progress=object(current,"pos");
        boolean novel=b.optBoolean("novel");
        LinearLayout panel=group(content,false,14);padding(panel,14,17);panel.setGravity(Gravity.CENTER);
        panel.setBackground(wash(tint,card,22));
        int h=Math.max(164,Math.min(286,(int)(width()*.58)));
        Art large=cover(panel,b.optString("cover"),1,title(b),(int)(h*.73),h,color->{
            panel.setBackground(wash(mix(tint,color,.42f),card,22));root.setBackground(wash(mix(bg,color,.23f),bg,0));
        });
        destination=large;large.setTransitionName("book-"+id);
        space(panel,0,13);label(panel,title(b),23,fg,true).setGravity(Gravity.CENTER);
        String format=current.optString("format"),editionName=ed.optString("name");
        note(panel,novel?"小说 · "+format:"漫画  ·  "+editionName+"  ·  "+vols.size()+" 卷"+
                (editionName.contains(format)?"":"  ·  "+format)).setGravity(Gravity.CENTER);
        if(novel){
            JSONObject target=progress.length()>0?progress:obj("vol",id(current),"page",1);
            volumeProgress=note(panel,place(progress));volumeProgress.setTag(id(current));volumeProgress.setGravity(Gravity.CENTER);
            space(panel,0,8);
            action(panel,progress.length()>0?"在手机上继续阅读":"在手机上开始阅读",true,()->read(target)).setEnabled(current.optBoolean("available"));
            space(panel,0,6);
            pair(panel,"从头开始",()->read(obj("vol",id(current),"begin",true)),"推送至 NS2",()->services.push(target));
            setting(panel,"本书阅读统计",TimePanel.duration(lib.time.summary(id,java.time.LocalDate.now()).total),()->times.open(id));
            if(!current.optString("issue").isEmpty())note(panel,current.optString("issue"));
        }else{
            if(lost)note(panel,"上次版本已不可用，请手动选定版本后再开始阅读。").setTextColor(alert);
            boolean blocked=lost||ed.optBoolean("missing")||!current.optBoolean("available");
            if(!lost&&blocked){
                note(panel,"原卷或图片不可用。可在书库管理中重新定位，或在下方手动选卷。").setTextColor(alert);
                link(panel,"管理来源",()->go("sources"));
            }else if(!lost&&progress.length()>0){
                volumeProgress=note(panel,a.getString(R.string.volume_progress,current.optString("caption"),place(progress),percentage(progress)));
                volumeProgress.setGravity(Gravity.CENTER);volumeProgress.setTag(id(current));
            }
            else note(panel,"尚未阅读").setGravity(Gravity.CENTER);
            space(panel,0,7);
            JSONObject target=progress.length()>0?progress:obj("vol",id(current),"page",1);
            action(panel,blocked?"请先选择可用卷册":progress.length()>0?"在手机上继续阅读":"在手机上开始阅读",true,()->read(target)).setEnabled(!blocked);
            space(panel,0,8);action(panel,"推送至 NS2",false,()->services.push(target)).setEnabled(!blocked);
            LinearLayout row=group(panel,true,0);
            TextView begin=link(row,"从头开始",()->read(obj("vol",id(vols.get(0)),"page",1)));
            begin.setEnabled(!lost&&vols.get(0).optBoolean("available"));flex(begin);
            if(editions.size()>1||lost)flex(link(row,"切换版本",()->choose("选择文件版本",editions.stream().map(e->e.optString("name")
                    +" · "+array(e,"volumes").length()+" 卷").toArray(String[]::new),n->change(id,"edition",id(editions.get(n))))));
            heading(content,"卷册");
            note(content,"点封面在手机打开，长按可指定页码、推送或选择展示封面。");
            if(!lost)gridVolumes(b,vols);
        }
        heading(content,"管理");
        LinearLayout manage=tile(content);
        setting(manage,"阅读位置保险","找回进度",()->recovery(id));
        setting(manage,"应用内书名",title(b),()->input("修改显示名","留空恢复目录名",title(b),false,t->change(id,"name",t)));
        setting(manage,"书单",b.optString("group","未分组"),()->setGroup(Collections.singletonList(id)));
        if(!novel){
            setting(manage,"本书阅读统计",TimePanel.duration(lib.time.summary(id,java.time.LocalDate.now()).total),()->times.open(id));
            setting(manage,"阅读书签",array(b,"marks").length()+" 枚",()->go("bookmarks"));
            setting(manage,"单本阅读偏好","独立设置",()->choose("应用到",new String[]{"手机","NS2"},n->pref(n==0?"phone":"ns",id)));
            setting(manage,"查看各卷进度","重置",()->volumesInfo(id,vols,true));
        }
        setting(manage,"原名与文件来源",b.optString("original"),()->volumesInfo(id,vols,false));
        setting(manage,"关联其他作品","前传、续作、外传",()->relations(b));
        for(String k:keys(object(b,"related"))){
            JSONObject linked=book(object(b,"related").optString(k));
            if(linked!=null)setting(manage,k,title(linked),()->{focus=id(linked);draw(true,0);});
        }
        setting(manage,"移出书架","保留原书和记录",()->unlink(Collections.singletonList(id))).setTextColor(alert);
    }

    private String recoveryLabel(JSONObject point){
        if(point.has("offset"))return place(point)+" · 章内 "+(int)(point.optDouble("y")*100)+"%";
        String label=description(point);
        return point.optDouble("y")>0?label+" · 页内 "+(int)(point.optDouble("y")*100)+"%":label;
    }
    private void recovery(String id){
        List<JSONObject> saved=new ArrayList<>();
        JSONObject current=obj();
        store.submit(()->{
            synchronized(lib){
                put(current,"rev",lib.revision(id));put(current,"point",copy(lib.last(id)));
                saved.addAll(lib.checkpoints(id));
            }
        },error->{
            if(!live()||!page.equals("detail")||!id.equals(focus))return;
            if(!error.isEmpty()){toast(error);return;}
            JSONObject latest=object(current,"point");
            long base=current.optLong("rev");
            ScrollView scroll=new ScrollView(a);
            LinearLayout box=group(null,false,0);padding(box,22,8);scroll.addView(box);
            if(latest.has("vol"))label(box,"当前  "+recoveryLabel(latest),14,accent,true);
            note(box,saved.isEmpty()?"暂无可恢复的位置。翻页或跳转后，手机会保留之前的位置。":
                    "手机保存两端最近的阅读位置，最多 "+Library.CHECKPOINT_LIMIT+" 条。");
            AlertDialog popup=dialog("阅读位置保险").setView(scroll).setNegativeButton("关闭",null).create();
            java.text.DateFormat format=new java.text.SimpleDateFormat("MM月dd日 HH:mm:ss",Locale.CHINA);
            for(JSONObject previous:saved){
                String when=format.format(new Date(previous.optLong("time")))+"  ·  "+
                        ("ns".equals(previous.optString("device"))?"NS2":"手机");
                String where=recoveryLabel(previous);
                LinearLayout item=group(box,false,7);padding(item,12,10);
                item.setBackground(round(tint,13));
                label(item,where,15,fg,true);note(item,when);
                click(item,()->{
                    popup.dismiss();
                    confirm("恢复到这个位置？",where+"\n"+when+"\n\n将更新双端续读位置，当前进度也会保留。","恢复",
                            ()->mutate(()->lib.recoverPosition(id,base,previous.optLong("rev")),
                            ()->toast("已恢复阅读位置")));
                });
            }
            popup.show();
        });
    }
    void gridVolumes(JSONObject b,List<JSONObject> volumes){
        int columns=width()>620?5:3;
        LinearLayout row=null;
        for(int i=0;i<volumes.size();i++){
            JSONObject v=volumes.get(i);
            if(i%columns==0)row=group(content,true,15);else space(row,12,0);
            LinearLayout box=group(row,false,0);flex(box);
            int w=(Math.min(760,width()-36)-(columns-1)*12)/columns;
            cover(box,id(v),1,v.optString("caption"),0,(int)(w*1.42),null);
            space(box,0,7);
            line(box,v.optString("caption"),14,fg).setGravity(Gravity.CENTER);
            String issue=(v.optBoolean("gap")?"前方缺卷 ":"")+(v.optBoolean("duplicate")?"卷号重复 ":"")+v.optString("issue");
            if(!issue.isEmpty())note(box,issue).setTextColor(alert);
            click(box,()->{
                if(v.optBoolean("duplicate")||v.optBoolean("gap"))volumeOptions(b,v);
                else read(obj("vol",id(v)));
            });
            box.setOnLongClickListener(view->{volumeOptions(b,v);return true;});
        }
        if(row!=null&&volumes.size()%columns!=0)for(int i=volumes.size()%columns;i<columns;i++){space(row,12,0);flex(group(row,false,0));}
    }
    void volumeOptions(JSONObject b,JSONObject v){
        String vol=id(v);JSONObject p=object(v,"pos");
        choose(v.optString("path"),new String[]{"手机打开该卷","手机指定页码","推送该卷至 NS2","推送指定页码","设为作品封面","查看原始信息"},n->{
            if(n==0)read(obj("vol",vol));
            if(n==2)services.push(p.has("page")?p:obj("vol",vol,"page",1));
            if(n==4)change(id(b),"cover",vol);
            if(n==5)volumesInfo(id(b),Collections.singletonList(v),false);
            if(n==1||n==3)pageCount(vol,total->number("第几页",Math.max(1,p.optInt("page")),1,total,k->{
                JSONObject target=obj("vol",vol,"page",k);
                if(n==1)read(target);else services.push(target);
            }));
        });
    }
    void pageCount(String id,Pick done){
        store.reads.execute(()->{
            try(Document doc=lib.engine.open(lib.volume(id))){
                int total=doc.count();ui.post(()->{if(live())done.choose(total);});
            }catch(Exception e){ui.post(()->toast(PhoneStore.error(e)));}
        });
    }
    void volumesInfo(String book,List<JSONObject> vols,boolean progress){
        StringBuilder info=new StringBuilder();
        for(JSONObject v:vols){
            if(progress)info.append(v.optString("caption")).append("    ").append(place(object(v,"pos")));
            else{
                info.append(v.optString("source")).append(" / ").append(v.optString("path")).append("\n");
                Catalog.Volume volume=lib.index.volumes.get(id(v));
                if(volume!=null&&volume.pages.size()==1&&volume.entry(1).image())info.append(volume.entry(1).name()).append("\n");
                if(volume!=null&&volume.pages.size()>1)info.append(volume.pages.size()).append(" 张 · ").append(volume.pages.get(0).name())
                        .append(" … ").append(volume.pages.get(volume.pages.size()-1).name()).append("\n");
                info.append(android.text.format.Formatter.formatFileSize(a,v.optLong("bytes")));
            }
            info.append("\n\n");
        }
        AlertDialog.Builder popup=dialog(progress?"各卷进度":"原始文件 · 只读").setMessage(info);
        if(progress)popup.setPositiveButton("重置整部作品", (d,n)->confirm("重置全部版本的进度？","所有卷的续读点、阅读记录和位置保险将清除。书签、收藏和原书保留。","重置",()->change(book,"reset",true)));
        popup.show();
    }
    void relations(JSONObject b){
        String[] labels={"前传","续作","外传"};
        choose("关联独立作品",labels,which->{
            List<JSONObject> options=new ArrayList<>(books);options.remove(b);
            List<String> names=new ArrayList<>();names.add("取消该关联");
            for(JSONObject other:options)names.add(title(other)+" · "+other.optString("original"));
            choose(labels[which],names.toArray(new String[0]),i->change(id(b),"related",obj("type",labels[which],"to",i==0?"":id(options.get(i-1)))));
        });
    }
    void bookmarks(String only){
        top("阅读书签");int count=0;
        for(JSONObject b:books){
            if(!only.isEmpty()&&!only.equals(id(b)))continue;
            for(JSONObject mark:rows(array(b,"marks"))){
                count++;
                Catalog.Volume v=lib.index.volumes.get(mark.optString("vol"));
                LinearLayout row=group(tile(content),true,0);
                int page=v==null?-1:v.ordinal(mark.optString("image"),mark.optInt("page"));
                cover(row,page<1?"":mark.optString("vol"),Math.max(1,page),"书签",58,83,null);space(row,14,0);
                LinearLayout info=group(row,false,0);flex(info);
                line(info,title(b),16,fg);
                note(info,v==null||page<1?"原卷或图片缺失":v.edition.name+" · "+v.caption()+" · 第 "+page+" 页");
                if(!mark.optString("note").isEmpty())label(info,mark.optString("note"),14,fg,false);
                click(row,()->read(mark));
                link(row,"管理",()->choose("书签",new String[]{"编辑备注","移除书签"},n->{
                    if(n==0)input("书签备注","记录这一页",mark.optString("note"),false,s->change(id(b),"note",obj("id",id(mark),"note",s)));
                    else confirm("移除书签","此操作不改变阅读进度。","移除",()->change(id(b),"unmark",mark));
                }));
            }
        }
        if(count==0)note(content,"阅读时打开工具栏，即可为当前页添加书签。");
    }
    // One full-width row per action. A long label can grow vertically even
    // when accessibility font scaling leaves little room on a narrow phone.
    TextView sourceAction(LinearLayout parent,String text,Runnable action){
        LinearLayout row=group(parent,true,0);
        row.setMinimumHeight(dp(50));padding(row,2,10);
        TextView title=label(row,text,15,fg,false);flex(title);
        space(row,10,0);icon(row,"chevron",16,muted);click(row,action);
        return title;
    }
    void sourceCard(Catalog.Source s,boolean file){
        LinearLayout source=tile(content);
        label(source,s.title,17,fg,true);
        String location=file?s.title:PhoneStore.location(Uri.parse(s.tree));
        if(!file)note(source,location);
        String date=s.scanned==0?"尚未完成":android.text.format.DateFormat.format("MM-dd HH:mm",s.scanned).toString();
        note(source,modeName(s.mode)+" · "+date);
        if(!file)note(source,s.files.size()+" 个文件 · "+s.novelCounts());
        if(!s.issue.isEmpty())note(source,s.issue).setTextColor(alert);
        if("comic".equals(s.mode))
            sourceAction(source,"同时导入小说",()->scan(Uri.parse(s.tree),true,"mixed"));
        if(file)sourceAction(source,"重新授权文件",this::openNovelFile);
        else sourceAction(source,"重新授权或定位",()->pick(s.mode,Uri.parse(s.tree)));
        String unlink=file?"解绑文件":"解绑文件夹";
        sourceAction(source,unlink,()->confirm(unlink+"？",location+
                "\n\n仅解除纸渡的读取授权，保留原书、进度和书签。其他来源中的同一本书仍可阅读。","解绑",
                ()->store.detach(s.tree,err->{
                    if(!live())return;
                    toast(err.isEmpty()?store.status:err);reload();
                }))).setTextColor(alert);
    }
    void sources(){
        top("书库管理");
        List<Catalog.Source> folders=new ArrayList<>(),files=new ArrayList<>();
        for(Catalog.Source s:lib.index.sources)(Catalog.NOVEL_FILE.equals(s.mode)?files:folders).add(s);
        LinearLayout box=tile(content);
        action(box,"导入文件夹",true,this::importFolder);
        note(box,"自动识别漫画、PDF 和小说，只读访问原书。");
        sourceAction(box,"单独导入小说",()->choose("单独导入小说",new String[]{"导入小说文件夹","打开小说文件"},
                i->{if(i==0)importNovels();else openNovelFile();}));
        if(!folders.isEmpty()||!files.isEmpty())
            sourceAction(box,"扫描书库",()->choose("扫描书库",new String[]{"增量检查","完整扫描"},i->scan(null,i==1)));
        scanState=note(box,store.status);
        heading(content,"已绑定文件夹 · "+folders.size());
        if(folders.isEmpty())note(content,"暂无绑定文件夹");
        for(Catalog.Source s:folders)sourceCard(s,false);
        if(!files.isEmpty()){
            heading(content,"单独授权的文件 · "+files.size());
            for(Catalog.Source s:files)sourceCard(s,true);
        }
        boolean firstRemoved=true;
        for(Catalog.Book b:lib.index.books.values())if(lib.record(b.id).optBoolean("removed")){
            if(firstRemoved){heading(content,"已移出书架");firstRemoved=false;}
            setting(content,lib.title(b),"恢复到书架",()->change(b.id,"removed",false));
        }
        List<JSONObject> missing=lib.missing();
        if(!missing.isEmpty()){
            heading(content,"待重新定位");
            note(content,"原卷不在当前索引。请先授权原目录，或明确选择一卷来关联已有记录。");
            for(JSONObject point:missing){
                setting(content,point.optString("label")+" · "+place(point),point.optBoolean("missingImage")?"重新定位原图":"关联卷册",()->relocate(point));
            }
        }
    }
    void relocate(JSONObject from){
        if(from.optBoolean("missingImage")){
            Catalog.Volume v=lib.index.volumes.get(from.optString("vol"));
            if(v==null||!v.available()){toast("请先授权原目录并刷新");return;}
            String[] images=new String[v.pages.size()];
            for(int i=0;i<images.length;i++)images[i]=(i+1)+" · "+v.entry(i+1).name();
            choose("选择新的原图位置",images,n->confirm("重新定位原图",place(from)+" → "+images[n]+
                    "\n仅关联本卷该图的阅读位置和书签，不会修改原图。","确认关联",
                    ()->mutate(()->lib.relocateImage(from,n+1),null)));
            return;
        }
        List<Catalog.Volume> all=new ArrayList<>();List<String> names=new ArrayList<>();
        for(Catalog.Volume v:lib.index.volumes.values())if(!v.edition.book.novel&&lib.enabled(v.edition.book.id)&&v.available()){
            all.add(v);names.add(lib.title(v.edition.book)+" · "+v.edition.name+" · "+v.name);
        }
        if(names.isEmpty()){toast("请先导入新位置");return;}
        choose("确认同一本原书",names.toArray(new String[0]),i->pageCount(all.get(i).id,n->
                confirm("关联已有进度和书签",place(from)+" → "+names.get(i)+"\n请确认该文件版本相同，已有目标进度不会被覆盖。","关联",()->
                        mutate(()->lib.relink(from,all.get(i).id,n),null))));
    }
    String modeName(String mode){
        switch(mode){
            case "categories":return "按分类整理";
            case "comic":return "仅漫画";
            case Catalog.NOVEL_FILE:return "小说文件";
            case "text":return "仅小说（TXT / EPUB）";
            case "book":return "单本作品";
            case "versions":return "按子目录分版本";
            case "mixed":return "混合书架";
            default:return "自动识别";
        }
    }
    void importFolder(){
        if(lib.requiresIndexRecovery()){
            confirm("重新建立目录索引","原索引格式异常。先在应用内另存受损索引，再重新关联书籍目录。原书与阅读记录不变。","继续",
                    ()->mutate(lib::startIndexRecovery,this::importFolder));
        }else pick(Catalog.AUTO);
    }
    void importNovels(){
        if(lib.requiresIndexRecovery()){importFolder();return;}
        pick("text");
    }
    void openNovelFile(){
        if(lib.requiresIndexRecovery()){importFolder();return;}
        a.startActivityForResult(PhoneStore.novelPicker(),36);
    }
    void pick(String mode){pick(mode,null);}
    void pick(String mode,Uri current){
        importMode=mode;a.startActivityForResult(store.picker(PhoneStore.Folder.BOOKS,current),31);
    }
    void scan(Uri add,boolean full){scan(add,full,importMode);}
    void scan(Uri add,boolean full,String mode){
        store.refresh(add,mode,full,msg->{
            if(!live())return;
            if(add!=null&&msg.isEmpty()){
                if("text".equals(mode)||"mixed".equals(mode)||Catalog.NOVEL_FILE.equals(mode)){
                    search="";filter=0;group="";category="小说";
                }
                if(Catalog.NOVEL_FILE.equals(mode)){
                    for(Catalog.Source source:lib.index.sources)if(source.tree.equals(add.toString())&&!source.files.isEmpty()){
                        Catalog.Entry entry=source.files.get(0);
                        if(!lib.enabled(entry.book))toast("这本书已移出书架，可在书库管理中恢复");
                        else if(!entry.problem.isEmpty())toast(entry.problem);
                        else read(obj("vol",entry.vol));
                        reload();return;
                    }
                }
            }
            toast(msg.isEmpty()?store.status:msg);reload();
        });
        if(store.scanning.get())toast(add==null?"正在检查书库":"正在识别书籍…");
    }
    // Retry the same scope and backup options only after the picker returned a destination.
    private void exportResult(int request,String file,String error){
        if(!live())return;
        if(!error.isEmpty()){
            dialog("导出失败").setMessage(error)
                    .setPositiveButton("重新选择",(d,n)->main.chooseExport(request)).show();
            return;
        }
        toast("已导出 "+file);
        if(request>=40&&page.equals("logs"))redraw();
    }
    void result(int request,int code,Intent data){
        if(code!=Activity.RESULT_OK||data==null||data.getData()==null)return;
        Uri selection=data.getData();
        if(request==31){scan(selection,false);return;}
        if(request==36){scan(selection,false,Catalog.NOVEL_FILE);return;}
        boolean includeRemoved=request==37||request==38;
        if((includeRemoved||request==32||request==33||request>=40&&request<49)&&store.scanning.get())
            toast("正在检查书库，完成后将继续导出");
        if(request>=40&&request<49){
            int scope=(request-40)/3,source=(request-40)%3;
            String file="PaperFerry-Logs-"+System.currentTimeMillis()+".zip";
            android.util.DisplayMetrics d=a.getResources().getDisplayMetrics();
            JSONObject env=obj("version",LabServer.VERSION,"android",Build.VERSION.RELEASE,"sdk",Build.VERSION.SDK_INT,
                    "model",Build.MODEL,"width",d.widthPixels,"height",d.heightPixels,"logging",store.log.mode());
            store.submitExport(()->store.export(selection,file,"application/zip",stream->store.log.export(stream,scope,source,env)),
                    err->exportResult(request,file,err));
            return;
        }
        if(request==32||request==33||includeRemoved){
            boolean config=request==33||request==38;
            String file="NS2-"+(config?"config":"progress")+"-"+System.currentTimeMillis()+".json";
            store.submitExport(()->store.export(selection,file,"application/json",stream->{
                JSONObject backup=lib.backup(config,includeRemoved);
                if(config)appendConfig(backup);
                stream.write(backup.toString().getBytes(UTF_8));
            }),err->exportResult(request,file,err));
        }
        if(request==34||request==35){
            boolean config=request==35;
            store.io.execute(()->{
                try{
                    JSONObject backup=store.readBackup(selection);
                    long snapshot=lib.generation;
                    int count=lib.restore(backup,config,false);
                    if(config)validateConfig(backup);
                    lib.verifyFiles(backup);
                    int skipped=config?lib.missingRelations(backup):0;
                    int removed=array(backup,"removedBooks").length();
                    ui.post(()->{
                        if(live())confirm(config?"应用配置":"恢复阅读进度","已核对 "+count+" 本作品。将替换相应记录，原始文件和来源授权不变。"+
                                (removed>0?"\n将保留 "+removed+" 本作品的移出状态。":"")+
                                (skipped>0?"\n将跳过 "+skipped+" 条目标缺失的作品关联，其他数据正常恢复。":"")+
                                (!config&&backup.has("readingTime")?(backup.optBoolean("partialTime")?
                                        "\n仅替换本次备份范围内的阅读时间及手动调整。":"\n此次恢复将替换全部阅读时间及手动调整。"):"")+
                                (lib.requiresDataRecovery()?"原数据异常，将在应用内保留受损文件。":""),"确认恢复",
                                ()->mutate(()->{
                                    synchronized(lib){
                                        require(snapshot==lib.generation,"确认期间书库或进度已变化，请重新核对备份");
                                        lib.restore(backup,config,true);
                                        if(config)restoreConfig(backup);
                                    }
                                },()->toast("恢复完成")));
                    });
                }catch(Exception error){ui.post(()->toast(PhoneStore.error(error)));}
            });
        }
    }

    void logs(){
        top("日志导出");
        Diagnostics log=store.log;
        LinearLayout status=tile(content);
        TextView detail=note(status,"正在读取日志概况…");
        store.submit(()->{
            Diagnostics.Stats s=log.stats();
            String last=s.nsLast==0?"暂无":new java.text.SimpleDateFormat("MM-dd HH:mm",Locale.getDefault()).format(new Date(s.nsLast));
            String size=android.text.format.Formatter.formatFileSize(a,s.bytes);
            ui.post(()->detail.setText(a.getString(R.string.log_status,size,s.sessions,last)));
        },e->{if(!e.isEmpty())detail.setText(e);});
        setting(status,"日志记录",log.enabled?"开启":"关闭",()->{
            log.enabled=!log.enabled;options.edit().putBoolean("logging",log.enabled).apply();redraw();
        });
        setting(status,"详细性能诊断",log.verbose?"开启":"关闭",()->{
            log.verbose=!log.verbose;options.edit().putBoolean("logDetails",log.verbose).apply();redraw();
        });
        note(status,"手机保存最近 7 天的记录，最多 20 MB。NS2 实时发送，断线不补传。详细诊断会增加网络请求。小说翻页、预读、排版与进度异常见 novel.jsonl，日志不包含正文或书签摘录。");
        setting(status,"标记刚刚发生的问题","记录时间",()->{
            if(!log.enabled){toast("请先开启日志记录");return;}
            log.phone("phone","markProblem");toast("已标记当前时间");redraw();
        });
        heading(content,"导出到本机文件夹");
        note(content,"在 NS2 打开上下连读漫画，从阅读器「设置 → 缓存」一键开始测试，按屏幕下方提示推摇杆和滑动。结束后选「最近一次会话」导出双端日志。");
        LinearLayout panel=tile(content);
        String lastFolder=store.lastLogFolder();
        if(!lastFolder.isEmpty())note(panel,"上次导出至 "+lastFolder);
        int scope=limit(options.getInt("logScope",0),0,2);
        setting(panel,"导出范围",Diagnostics.SCOPES[scope],()->choose("导出范围",Diagnostics.SCOPES,n->{
            options.edit().putInt("logScope",n).apply();redraw();
        }));
        for(int i=0;i<3;i++){
            int source=i;
            setting(panel,new String[]{"导出双端日志","仅导出手机日志","仅导出 NS2 日志"}[i],"ZIP",
                    ()->main.chooseExport(40+scope*3+source));
        }
        note(panel,"包括版本、设备型号、操作耗时、缓冲与错误摘要。排除书名、图像、文件路径、地址和凭据。不会自动上传。");
        setting(panel,"清空日志","仅本机",()->confirm("清空全部日志？","不会影响阅读记录、书库或已经导出的文件。","确认清空",
                ()->store.submit(log::clear,e->{toast(e.isEmpty()?"日志已清空":e);if(live()&&page.equals("logs"))redraw();}))).setTextColor(alert);
    }
    void settings(){
        top("设置");
        LinearLayout read=tile(content);
        setting(read,"手机外观与阅读",CHOICES.get("theme")[lib.prefs("phone","").optInt("theme")],()->pref("phone",""));
        setting(read,"NS2 显示与阅读",CHOICES.get("theme")[lib.prefs("ns","").optInt("theme")],()->pref("ns",""));
        setting(read,"手柄按键映射","校准与动作",this::mapping);
        setting(read,"阅读统计","查看与修改",()->times.open(""));
        setting(read,"首页模块","管理显示",this::modules);
        LinearLayout data=tile(content);
        setting(data,"书库管理","来源与扫描",()->go("sources"));
        setting(data,"阅读记录","查看全部",()->go("history"));
        setting(data,"我的书签","编辑备注",()->go("marks"));
        setting(data,"数据与备份","导入与恢复",()->go("data"));
        setting(data,"日志导出","手机与 NS2 · ZIP",()->go("logs"));
        heading(content,"高级");
        LinearLayout advanced=tile(content);
        toggle(advanced,"打开应用时启动服务","autoStart",false);
        setting(tile(content),"关于纸渡",LabServer.VERSION,()->go("about"));
    }
    void modules(){
        String[] flags={"hero","recent","added","timeCard"};
        boolean[] now=new boolean[flags.length];for(int i=0;i<flags.length;i++)now[i]=options.getBoolean(flags[i],true);
        dialog("显示首页模块").setMultiChoiceItems(new String[]{"继续阅读大卡片","最近阅读","最近添加","今日阅读统计"},now,(d,n,on)->now[n]=on)
                .setPositiveButton("应用",(d,n)->{
                    for(int i=0;i<flags.length;i++)options.edit().putBoolean(flags[i],now[i]).apply();
                }).show();
    }
    void toggle(LinearLayout l,String text,String key,boolean fallback){
        boolean on=options.getBoolean(key,fallback);
        setting(l,text,on?"开启":"关闭",()->{options.edit().putBoolean(key,!on).apply();redraw();});
    }
    void pref(String device,String book){preferenceBook=book;preferenceTarget=device;go("preferences");}
    void chooseBackground(String name,String[] names,int current,Pick save){
        final int[] colors={0xff000000,0xff252627,0xff555555,0xffd6d6d6,0xffffffff,0xffe8dfca};
        ArrayAdapter<String> choices=new ArrayAdapter<String>(main,android.R.layout.simple_list_item_1,names){
            @Override public View getView(int position,View recycled,ViewGroup parent){
                TextView row=(TextView)super.getView(position,recycled,parent);
                android.graphics.drawable.GradientDrawable dot=new android.graphics.drawable.GradientDrawable();
                dot.setShape(android.graphics.drawable.GradientDrawable.OVAL);
                dot.setColor(colors[position]);dot.setStroke(dp(1),0xff888888);
                dot.setSize(dp(24),dp(24));
                row.setCompoundDrawablesRelativeWithIntrinsicBounds(dot,null,null,null);
                row.setCompoundDrawablePadding(dp(12));row.setText(position==current?main.getString(R.string.selected_paper,names[position]):names[position]);
                return row;
            }
        };
        dialog(name).setAdapter(choices,(d,i)->save.choose(i)).show();
    }
    void saveReadingOption(PhoneStore.Work change){
        store.submit(change,err->{
            if(!live())return;
            if(!err.isEmpty()){toast(err);return;}
            if(page.equals("preferences")||page.equals("settings"))redraw();
            if(ready&&seen!=lib.phoneGeneration)reload();
        });
    }
    void preferences(){
        String target=preferenceTarget,book=preferenceBook;
        boolean phone=target.equals("phone");
        top((phone?"手机":"NS2")+(book.isEmpty()?"偏好":" · 单本设置"));
        note(content,book.isEmpty()?"设置将用于当前设备。单本已设置的项目优先。":"仅修改这一本书。未修改的项目继续使用全局设置。");
        if(!phone&&book.isEmpty()){
            LinearLayout prefetch=tile(content);
            setting(prefetch,"手机端双向预读",TimePanel.MODES[limit(lib.aheadMode,0,4)],()->
                choose("手机端双向预读",TimePanel.MODES,i->{
                    options.edit().putInt("aheadMode",i).apply();applyLocalOptions();redraw();
                }));
            note(prefetch,"手机渲染上下图带，NS2 在阅读期间临时接收相邻内容。关闭会同时停止两端预读。");
        }
        JSONObject current=lib.prefs(target,book);
        LinearLayout box=null;
        for(String key:TITLES.keySet()){
            if(key.equals("diagnostic")||key.equals("pointer")||!phone&&PHONE_ONLY.contains(key)||phone&&NS_ONLY.contains(key)||!book.isEmpty()&&GLOBAL_ONLY.contains(key))continue;
            if(key.equals("fit")&&current.optInt("layout")>=3||key.equals("seam")&&current.optInt("layout")!=4)continue;
            if(!phone&&Arrays.asList("delay","interval").contains(key)&&current.optInt("repeat")==2)continue;
            if(key.equals("theme"))heading(content,"外观");
            if(key.equals("quality"))heading(content,"画质和操作");
            if(box==null||key.equals("theme")||key.equals("quality"))box=tile(content);
            if(Arrays.asList("left","right","top","bottom").contains(key)&&current.optInt("crop")!=2)continue;
            if((key.equals("pixels")||key.equals("jpeg"))&&current.optInt("quality")!=3)continue;
            String[] choices=CHOICES.get(key);
            if(phone&&key.equals("paper"))choices=Arrays.copyOf(choices,2);
            if(!phone&&key.equals("fit"))choices=new String[]{"自动","完整显示","适高","适宽"};
            if(!phone&&key.equals("layout"))choices=new String[]{"自动","单页","双页","横屏单页","上下连读"};
            if(phone&&key.equals("layout"))choices=Arrays.copyOf(choices,4);
            if(!phone&&key.equals("theme"))choices=Arrays.copyOf(choices,2);
            if(!phone&&key.equals("windowNotice"))note(box,"从打开书架网页起按 19 分 40 秒估算，预留约 20 秒。提醒开启时，最后 30 秒显示倒计时。实际关闭时间由主机决定。");
            if(!phone&&key.equals("shoulders"))note(box,"默认 ZL / ZR 翻页，L 缩小、R 放大。漫画调倍率，小说调字号。沿用原键位可恢复自定义分工。");
            if(!phone&&key.equals("fullscreen"))note(box,"整个 NS2 · 续读时也会申请全屏。若需手势，将在首次有效交互时重试。");
            int value=current.optInt(key);
            String name=TITLES.get(key),label=choices==null?Integer.toString(value):choices[value];
            if(key.equals("stripZoom")){
                label=value+"%";
                note(box,"上下连读会按书记住实际倍率。可在单本设置中恢复跟随全局。");
            }
            if(key.equals("delay")||key.equals("interval"))label=(value/1000f)+" 秒";
            boolean independent=!book.isEmpty()&&object(lib.record(book),target).has(key);
            if(!phone&&GLOBAL_ONLY.contains(key))label="整个 NS2 · "+label;
            if(!book.isEmpty())label=(independent?"本书 · ":"跟随 · ")+label;
            String[] options=choices;
            setting(box,name,label,()->{
                Pick save=n->saveReadingOption(()->lib.settings(target,book,obj(key,n),false));
                if(!phone&&key.equals("paper"))chooseBackground(name,options,value,save);
                else if(options!=null)choose(name,options,save);
                else{int[] range=RANGES.get(key);number(name,value,range[0],range[1],save);}
            });
            if(independent)link(box,"让「"+name+"」跟随默认",()->saveReadingOption(()->lib.inherit(target,book,key)));
        }
        action(content,book.isEmpty()?"恢复本端默认值":"恢复跟随全局",false,()->confirm("重置偏好","仅重置当前范围，进度、按键校准和其他设备不受影响。","重置",
                ()->saveReadingOption(()->lib.settings(target,book,obj(),true))));
    }
    void mapping(){
        store.io.execute(()->{
            try{
                JSONObject config=main.db.settings();
                ui.post(()->{if(live())mapping(config);});
            }catch(Exception e){ui.post(()->toast(PhoneStore.error(e)));}
        });
    }
    void mapping(JSONObject config){
        JSONObject keys=object(config,"keys");
        if(keys.length()==0){
            dialog("手柄映射").setMessage("十字方向与 4–7 为默认候选。请在 NS2 的设置中打开按键校准，采集真实通道后在此修改。A、B、X、Y 由系统保留。").show();
            return;
        }
        List<String> names=keys(keys);names.removeIf(n->n.matches("[ABXY]"));Collections.sort(names);
        List<String> labels=new ArrayList<>();
        for(String name:names){
            JSONObject entry=object(keys,name);
            labels.add(name+" · "+entry.optString("pad")+" "+entry.optString("key")+" → "+entry.optString("action")+(entry.optBoolean("confirmed")?" · 已确认":" · 候选"));
        }
        labels.add("重置所有按键映射");
        choose("映射 · 重连阅读页后使用",labels.toArray(new String[0]),n->{
            if(n==names.size()){
                confirm("重置按键","将清除已保存的通道校准，返回候选映射。","重置",()->mutate(()->main.db.resetSettings(),()->toast("已恢复候选映射")));return;
            }
            String[] actions="none prev next left right up down in out menu ok back fit dual retry bookmark toc recent favorite settings".split(" ");
            choose("设置 "+names.get(n)+" 的动作","未绑定 上一页 下一页 向左 向右 向上 向下 放大 缩小 菜单 确认 返回 适屏 单双页 重试 书签 目录 最近阅读 收藏 设置".split(" "),k->{
                put(object(keys,names.get(n)),"action",actions[k]);
                mutate(()->main.db.settings(config),()->toast("已保存，请重新进入阅读页"));
            });
        });
    }
    private void chooseBackup(boolean config){
        store.io.execute(()->{
            int[] count=lib.removedSummary();
            ui.post(()->{
                if(!live()||!page.equals("data"))return;
                int normal=config?33:32;
                if(count[0]==0){main.chooseExport(normal);return;}
                dialog("是否包含已移出的作品？")
                    .setMessage("已移出 "+count[0]+" 本，其中 "+count[1]+" 本有阅读记录或书签。"+
                        (config?"本次导出作品配置与关联。":"本次导出进度、书签和阅读时间。"))
                    .setPositiveButton("包含已移出作品",(d,n)->main.chooseExport(config?38:37))
                    .setNeutralButton("仅备份书架作品",(d,n)->main.chooseExport(normal))
                    .setNegativeButton("取消",null).show();
            });
        });
    }
    void data(){
        top("数据与备份");
        LinearLayout files=tile(content);
        TextView storage=note(files,"正在统计…");
        store.io.execute(()->{
            String size=android.text.format.Formatter.formatFileSize(a,bytes(a.getFilesDir())+bytes(new File(a.getApplicationInfo().dataDir,"shared_prefs")));
            ui.post(()->storage.setText(a.getString(R.string.storage_usage,size)));
        });
        note(files,"进度备份包含阅读时间及手动调整。备份不含原书和目录授权。恢复前先重新授权相同来源。");
        for(boolean config:new boolean[]{false,true}){
            String label=config?"配置":"进度与书签";
            setting(files,"导出"+label,"JSON",()->chooseBackup(config));
            setting(files,"恢复"+label,"先验证",()->a.startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                    .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),config?35:34));
        }
        LinearLayout clear=tile(content);
        setting(clear,"清除应用内部数据","需二次确认",()->confirm("清除应用数据？","所有授权、进度、书签、偏好和诊断记录将被清除。请先备份，原书不受影响。","继续",
                ()->confirm("最后确认","系统会终止服务并清除本应用的内部数据。无法撤销。","确认清除",()->{
                    if(!a.getSystemService(ActivityManager.class).clearApplicationUserData())toast("系统未执行清除");
                }))).setTextColor(alert);
    }
    long bytes(File f){
        if(f.isFile())return f.length();long sum=0;File[] list=f.listFiles();
        if(list!=null)for(File item:list)sum+=bytes(item);return sum;
    }
    void applyLocalOptions(){
        lib.aheadMode=limit(options.getInt("aheadMode",2),0,4);
        lib.time.pauseMinutes=options.getInt("pauseMinutes",5);
        LabServer server=LabService.server;
        if(server!=null&&server.hub!=null)server.hub.bands.clear();
    }
    static final List<String> FLAGS=Arrays.asList("directReader","hero","recent","added","timeCard","list","autoStart");
    void appendConfig(JSONObject out)throws Exception{
        JSONObject ui=obj();
        for(String f:FLAGS)if(options.contains(f))put(ui,f,options.getBoolean(f,false));
        for(String f:new String[]{"port","proxyPort","proxyMode","proxyTarget","quickTarget","sort","aheadMode","pauseMinutes"})if(options.contains(f))put(ui,f,options.getInt(f,0));
        put(out,"app",ui);put(out,"mapping",main.db.settings());
    }
    void validateConfig(JSONObject data)throws Exception{
        require(data.optJSONObject("app")!=null&&data.optJSONObject("mapping")!=null,"配置不完整");
        JSONObject ui=object(data,"app"),keys=object(data,"mapping");
        if(keys.length()>0)Records.validated(keys);
        for(String k:keys(ui)){
            if(FLAGS.contains(k))require(ui.opt(k) instanceof Boolean,"配置值类型错误");
            else {
                int value=ui.optInt(k,-1);
                require(ui.opt(k) instanceof Number&&ui.optDouble(k)==value&&value>=0&&(
                        (k.equals("proxyMode")||k.equals("proxyTarget")||k.equals("quickTarget"))&&value<5||
                        (k.equals("sort")&&value<=2)||(k.equals("aheadMode")&&value<=4)||
                        (k.equals("pauseMinutes")&&Arrays.asList(0,3,5,10,15).contains(value))||
                        (k.equals("port")||k.equals("proxyPort"))&&value>=1024&&value<=65535),"配置无效");
            }
        }
        require(ui.optInt("port",8080)!=ui.optInt("proxyPort",8888),"网页和代理端口不能相同");
    }
    void restoreConfig(JSONObject data)throws Exception{
        JSONObject values=object(data,"app"),keys=object(data,"mapping");
        if(keys.length()>0)main.db.settings(keys);else main.db.resetSettings();
        SharedPreferences.Editor edit=options.edit();
        for(String k:keys(values))if(FLAGS.contains(k))edit.putBoolean(k,values.optBoolean(k));else edit.putInt(k,values.optInt(k));
        edit.apply();sort=options.getInt("sort",0);list=options.getBoolean("list",false);applyLocalOptions();
    }
}
