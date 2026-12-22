package lab.ns2;

import android.app.Dialog;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.net.Uri;
import android.os.Build;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** Phone-only public links. Drawing this screen never contacts either service. */
final class AboutPage {
    private static final String REPO="https://github.com/loumengxinshang/PaperFerry";
    private static final String PAN="https://pan.baidu.com/s/13ASSmEvAa1wQIhvqdr8mjg";
    private static final String CODE="m9ax";
    private static final String DOWNLOAD=PAN+"\n提取码："+CODE;
    private static final String SHARE="纸渡 PaperFerry\n用 Switch 2 看漫画、读小说。\n\n百度网盘下载：\n"+
            DOWNLOAD+"\n\nGitHub：\n"+REPO;

    private final Studio ui;
    private Dialog popup;

    AboutPage(Studio ui){this.ui=ui;}

    void show(){
        ui.top("关于纸渡");
        LinearLayout body=ui.content;
        LinearLayout brand=ui.group(body,false,12);
        brand.setGravity(Gravity.CENTER_HORIZONTAL);
        ui.padding(brand,8,18);
        ImageView logo=new ImageView(ui.a);
        logo.setImageResource(R.drawable.pf_brand);
        brand.addView(logo,ui.params(ui.dp(72),ui.dp(72),13));
        ui.label(brand,"纸渡 PaperFerry",22,ui.fg,true).setGravity(Gravity.CENTER);
        ui.note(brand,LabServer.VERSION).setGravity(Gravity.CENTER);
        ui.space(brand,0,6);
        ui.label(brand,"让故事抵达另一块屏幕。",15,ui.accent,false).setGravity(Gravity.CENTER);

        ui.heading(body,"下载与更新");
        LinearLayout downloads=ui.tile(body);
        LinearLayout pan=row(downloads,"百度网盘","国内下载 · Android 安装包",false);
        ui.click(pan,this::downloadSheet);
        rule(downloads);
        LinearLayout github=row(downloads,"GitHub","项目源码 · 下载与更新",true);
        ui.click(github,()->open(REPO));
        github.setOnLongClickListener(v->{copy("GitHub 仓库地址",REPO);return true;});

        ui.heading(body,"帮助与反馈");
        LinearLayout help=ui.tile(body);
        external(help,"使用教程","/blob/main/docs/使用指南.md");
        rule(help);
        external(help,"更新记录","/releases");
        rule(help);
        external(help,"问题反馈","/issues");

        ui.space(body,0,6);
        ui.action(body,"分享纸渡给朋友",true,this::share);
        ui.space(body,0,10);
        ui.note(body,"书架使用明文 HTTP，没有独立密码。请只在可信个人热点上开启，读完停止服务。");
    }

    private LinearLayout row(LinearLayout parent,String title,String hint,boolean external){
        LinearLayout row=ui.group(parent,true,0);
        ui.padding(row,2,8);
        row.setMinimumHeight(ui.dp(hint.isEmpty()?50:68));
        LinearLayout text=ui.group(row,false,0);
        ui.flex(text);
        ui.label(text,title,16,ui.fg,!hint.isEmpty());
        if(!hint.isEmpty()){
            ui.space(text,0,3);
            ui.label(text,hint,13,ui.muted,false);
        }
        ui.space(row,10,0);
        ui.icon(row,external?"external":"chevron",16,external?ui.accent:ui.muted);
        return row;
    }

    private void rule(LinearLayout parent){
        View line=new View(ui.a);
        line.setBackgroundColor(ui.soft);
        parent.addView(line,ui.F,Math.max(1,ui.dp(.75f)));
    }

    private void external(LinearLayout parent,String title,String path){
        ui.click(row(parent,title,"",true),()->open(REPO+path));
    }

    private void open(String url){
        // Encode non-ASCII path segments for external browsers and app handlers.
        Intent view=new Intent(Intent.ACTION_VIEW,Uri.parse(Uri.encode(url,":/?=&")));
        launch(view,"没有可打开此链接的应用","复制链接",url);
    }

    private void share(){
        Intent send=new Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_SUBJECT,"纸渡 PaperFerry").putExtra(Intent.EXTRA_TEXT,SHARE);
        launch(Intent.createChooser(send,"分享纸渡给朋友"),"无法打开系统分享面板","复制分享内容",SHARE);
    }

    private void launch(Intent intent,String message,String button,String text){
        try{ui.a.startActivity(intent);}
        catch(ActivityNotFoundException|SecurityException ex){
            if(ui.live())present(ui.dialog(message).setMessage(text)
                    .setPositiveButton(button,(d,n)->copy("纸渡",text)).create());
        }
    }

    private void copy(String name,String text){
        try{
            ClipboardManager clipboard=ui.a.getSystemService(ClipboardManager.class);
            if(clipboard!=null){
                clipboard.setPrimaryClip(ClipData.newPlainText(name,text));
                if(Build.VERSION.SDK_INT<33)ui.toast("已复制"+name);
                return;
            }
        }catch(SecurityException ignored){}
        ui.toast("无法复制，请检查剪贴板权限");
    }

    void dismiss(){
        if(popup!=null){popup.dismiss();popup=null;}
    }

    private void present(Dialog dialog){
        dismiss();
        popup=dialog;
        dialog.setOnDismissListener(d->{if(popup==dialog)popup=null;});
        dialog.show();
    }

    private void downloadSheet(){
        if(!ui.live())return;
        Dialog sheet=new Dialog(ui.a,ui.light?android.R.style.Theme_Material_Light_Dialog_NoActionBar:
                android.R.style.Theme_Material_Dialog_NoActionBar);
        ScrollView scroll=new ScrollView(ui.a);
        scroll.setBackground(ui.round(ui.card,24));
        scroll.setClipToOutline(true);
        LinearLayout box=ui.group(null,false,0);
        ui.padding(box,20,18);
        scroll.addView(box);
        LinearLayout title=ui.group(box,true,0);
        ui.flex(ui.label(title,"百度网盘",20,ui.fg,true));
        ui.iconButton(title,"close","关闭",sheet::dismiss);
        ui.note(box,"纸渡 Android 安装包");
        ui.space(box,0,12);
        LinearLayout code=ui.group(box,true,18);
        code.setBackground(ui.round(ui.tint,14));ui.padding(code,14,4);
        ui.label(code,"提取码",14,ui.muted,false);
        ui.space(code,10,0);
        TextView value=ui.label(code,CODE,19,ui.fg,true);
        value.setLetterSpacing(.06f);ui.flex(value);
        TextView copy=ui.link(code,"复制",()->copy("提取码",CODE));
        copy.setContentDescription("复制提取码");copy.setMinHeight(ui.dp(48));
        ui.action(box,"打开百度网盘",true,()->{sheet.dismiss();open(PAN+"?pwd="+CODE);});
        ui.space(box,0,10);
        ui.action(box,"复制分享链接",false,()->{copy("分享链接和提取码",DOWNLOAD);sheet.dismiss();});
        sheet.setContentView(scroll);
        sheet.setCanceledOnTouchOutside(true);
        Window window=sheet.getWindow();
        window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        window.setGravity(Gravity.BOTTOM|Gravity.CENTER_HORIZONTAL);
        window.setDimAmount(.38f);
        window.getAttributes().y=ui.dp(12);
        present(sheet);
        window.setLayout(ui.dp(Math.min(520,ui.width()-24)),ui.W);
        ui.animate(scroll);
    }
}
