package lab.ns2;

import android.app.Dialog;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.text.Layout;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Phone-only public links. Drawing this screen never contacts either service. */
final class AboutPage {
    private static final String REPO="https://github.com/loumengxinshang/PaperFerry";
    private static final String PAN="https://pan.baidu.com/s/13ASSmEvAa1wQIhvqdr8mjg";
    private static final String CODE="m9dx";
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
        LinearLayout pan=ui.group(downloads,true,0);
        ui.flex(ui.label(pan,"百度网盘",16,ui.fg,true));
        LinearLayout open=ui.group(pan,true,0);
        open.getLayoutParams().width=ui.W;
        open.setMinimumHeight(ui.dp(48));
        ui.label(open,"打开网盘",14,ui.accent,true);
        ui.space(open,4,0);
        ui.icon(open,"external",15,ui.accent);
        open.setContentDescription("打开百度网盘");
        ui.click(open,this::openDownload);
        address(downloads,PAN,"网盘链接和提取码",DOWNLOAD);
        LinearLayout code=ui.group(downloads,true,0);
        ui.label(code,"提取码",14,ui.muted,false);
        ui.space(code,8,0);
        ui.flex(ui.label(code,CODE,16,ui.fg,true));
        TextView copyCode=ui.link(code,"复制",()->copy("提取码",CODE));
        copyCode.setContentDescription("复制提取码");
        copyCode.setMinHeight(ui.dp(48));
        copyCode.setMinWidth(ui.dp(60));
        rule(downloads);
        ui.space(downloads,0,14);
        ui.label(downloads,"GitHub",16,ui.fg,true);
        ui.space(downloads,0,6);
        address(downloads,REPO,"GitHub 仓库地址",REPO);

        ui.heading(body,"帮助与反馈");
        LinearLayout help=ui.tile(body);
        helpLink(help,"使用教程","/blob/main/docs/使用指南.md");
        rule(help);
        helpLink(help,"更新记录","/releases");
        rule(help);
        helpLink(help,"问题反馈","/issues");

        ui.space(body,0,6);
        ui.action(body,"分享纸渡给朋友",true,this::share);
        ui.space(body,0,10);
        ui.note(body,"书架使用明文 HTTP，没有独立密码。请只在可信个人热点上开启，读完停止服务。");
    }

    private void address(LinearLayout parent,String url,String name,String clipboardText){
        LinearLayout row=ui.group(parent,true,0);
        row.setBaselineAligned(false);
        TextView value=ui.label(row,url,14,ui.muted,false);
        value.setTextDirection(View.TEXT_DIRECTION_LTR);
        value.setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NONE);
        ui.flex(value);
        ui.space(row,10,0);
        TextView button=ui.link(row,"复制",()->copy(name,clipboardText));
        button.setContentDescription("复制"+name);
        button.setMinHeight(ui.dp(48));
        button.setMinWidth(ui.dp(60));
        button.setBackground(ui.round(ui.tint,14));
    }

    private void rule(LinearLayout parent){
        View line=new View(ui.a);
        line.setBackgroundColor(ui.soft);
        parent.addView(line,ui.F,Math.max(1,ui.dp(.75f)));
    }

    private void helpLink(LinearLayout parent,String title,String path){
        LinearLayout row=ui.group(parent,true,0);
        row.setMinimumHeight(ui.dp(50));
        ui.flex(ui.label(row,title,16,ui.fg,false));
        ui.space(row,10,0);
        ui.label(row,"复制链接",14,ui.accent,true);
        ui.click(row,()->copy(title+"链接",REPO+path));
    }

    private void openDownload(){
        Intent view=new Intent(Intent.ACTION_VIEW,Uri.parse(PAN+"?pwd="+CODE));
        launch(view,"没有可打开此链接的应用","复制链接和提取码",DOWNLOAD);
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
}
