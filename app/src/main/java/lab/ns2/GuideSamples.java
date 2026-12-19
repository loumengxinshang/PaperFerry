package lab.ns2;

import android.graphics.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import static lab.ns2.Catalog.*;

/** Original, optional samples. Only the normal index and reading progress are stored. */
final class GuideSamples {
    private static final String NOVEL="paperferry:evening-v1",COMIC="paperferry:boat-v1";
    private static final int WIDTH=900,HEIGHT=1260;
    private static final String STORY=
        "第一章　慢一班的船\n\n"+
        "渡口的钟总比镇上的慢一刻钟。小时候我问父亲，为什么不把它拨快一点。他正蹲在跳板上收缆绳，指了指远处坡顶的小学，说，等你长大了就知道了。\n\n"+
        "我以为长大是件很远的事。后来桥修通了，河边的石阶长了青苔。十几年后我拖着箱子回来，才发现自己已经比父亲说这句话的时候大了两岁。\n\n"+
        "那是渡船最后一天营运。我在桥头下车，沿着堤岸往回走。黄昏时河水涨了，几株细瘦的柳树泡在水里，只有枝梢还在风里轻轻地摆。售票窗前挂着一块新的木牌，写着末班六点。\n\n"+
        "手机上是六点零七分。\n\n"+
        "我跑下石阶。船还停在原处，船头一盏小灯刚刚亮起来。父亲穿着他的蓝布工作服，正拿一把小刷子，仔仔细细地扫掉长椅上的瓜子壳。\n\n"+
        "“赶得巧。”他说，接过我的箱子，往舱里让了让。\n\n"+
        "我掏出两枚硬币，他摇头说今天不要票。我问还有谁要来，他朝坡上的小路看了一眼，说，再等一会儿。\n\n"+
        "第二章　六点一刻\n\n"+
        "先到的是两个背书包的孩子。一个跑得快，到了河边才想起同伴，又回过头去拉她。紧跟着是推着自行车的女人，车筐里满满一篮菜，几根葱叶上还沾着泥。\n\n"+
        "女人把车靠好，从筐底摸出一包热乎乎的栗子递给父亲。她说，明天开始就得骑车过桥了，多绕两里路，怕是赶不上接小的放学。父亲把纸袋打开，分了一半给孩子们。\n\n"+
        "远处的钟楼敲了一下。渡口的分针这才慢慢爬到正上方。\n\n"+
        "“以前你们四点半放学，走到这里刚好十五分钟。”父亲解下缆绳，“你呢，还得去小卖部看一眼新到的连环画。”\n\n"+
        "我想起从前一路跑下坡，隔着芦苇丛远远看见那盏灯，就知道自己又赶上了。原来每一个以为刚刚好的傍晚，都有人在这里等。\n\n"+
        "第三章　到岸\n\n"+
        "船到对岸的时候，天已经黑透了。孩子们上了坡，一前一后两点小小的手电光，很快隐进树影里。\n\n"+
        "父亲从驾驶室里取下那只钟。我伸手去接，发现钟背面贴着一张泛黄的纸条，上面有一张歪歪扭扭的渡船时刻表，最后一行写着，星期五，值日，晚十分钟。那是我小学三年级的字。\n\n"+
        "“这个还要吗？”他问。\n\n"+
        "“要。”我把钟装进行李箱的夹层，又把纸条抚平。\n\n"+
        "回家的路上，父亲走得很慢。走到坡顶，我停下来等他。他摆摆手，让我先走，说饭菜凉了就不好吃了。\n\n"+
        "我站在路灯下，一直等到他的影子和我的影子碰在一起。";
    static boolean source(String tree){return NOVEL.equals(tree)||COMIC.equals(tree);}
    static boolean story(String uri){return (NOVEL+"/1").equals(uri);}
    static InputStream text(){return new ByteArrayInputStream(STORY.getBytes(StandardCharsets.UTF_8));}
    static boolean picture(String uri){
        return uri.startsWith(COMIC+"/")&&uri.length()==COMIC.length()+2&&"1234".indexOf(uri.charAt(uri.length()-1))>=0;
    }
    static String add(Library library,boolean novel)throws IOException{
        Source source=new Source(novel?NOVEL:COMIC,novel?"晚渡":"纸船","book");
        for(int i=1;i<=(novel?1:4);i++){
            String uri=source.tree+"/"+i;
            Entry e=new Entry(key(uri),uri,novel?"晚渡.txt":"0"+i+".jpg",novel?STORY.getBytes(StandardCharsets.UTF_8).length:1,1);
            if(!novel){e.width=WIDTH;e.height=HEIGHT;}
            e.classify(source,Collections.singletonList(key(source.tree)));
            source.files.add(e);
        }
        source.scanned=System.currentTimeMillis();
        library.update(source);
        Entry first=source.files.get(0);
        if(!library.enabled(first.book))library.change(first.book,"removed",false);
        return first.vol;
    }
    // Render the requested region directly, including continuous and cropped layouts.
    static Bitmap draw(String uri,Rect region,int scale){
        int page=uri.charAt(uri.length()-1)-'1';
        Bitmap b=Bitmap.createBitmap(Math.max(1,region.width()/scale),Math.max(1,region.height()/scale),Bitmap.Config.ARGB_8888);
        Canvas c=new Canvas(b);
        c.scale((float)b.getWidth()/region.width(),(float)b.getHeight()/region.height());
        c.translate(-region.left,-region.top);
        Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
        int ink=0xff143f48,paper=0xfffff7e5;
        int[] sky={0xffffda9a,0xfffdad78,0xff365673,0xffabcfc6};
        String[] captions={"我把一封信，折成了船。","它追着落日，穿过小桥。","半夜，有一盏灯为它亮着。","天亮时，回信到了。"};
        c.drawColor(paper);p.setColor(ink);p.setTextSize(38);c.drawText("纸船",60,88,p);
        p.setTextSize(25);c.drawText("0"+(page+1)+"   /   04",731,88,p);
        c.save();c.clipRect(56,130,844,996);
        c.drawColor(sky[page]);p.setColor(paper);
        c.drawCircle(page==2?220:624,page==1?560:341,page==2?75:121,p);
        for(int i=0;i<3;i++){
            p.setColor(new int[]{0xff749b92,0xff407780,ink}[i]);
            Path bank=new Path();bank.moveTo(0,750);
            for(int x=0;x<=900;x+=20)bank.lineTo(x,(float)(535+60*i+68*Math.sin(x*.009+page*2+i)));
            bank.lineTo(900,750);c.drawPath(bank,p);
        }
        if(page==1){
            p.setColor(ink);p.setStrokeWidth(55);p.setStyle(Paint.Style.STROKE);
            c.drawArc(-170,366,1070,1100,180,180,false,p);p.setStyle(Paint.Style.FILL);
        }
        if(page>=2){
            int x=page==2?652:218;
            p.setColor(ink);c.drawRect(x-54,462,x+54,704,p);
            Path roof=new Path();roof.moveTo(x-85,467);roof.lineTo(x,380);roof.lineTo(x+85,467);c.drawPath(roof,p);
            p.setColor(0xffffd690);c.drawRect(x-30,480,x+30,534,p);
        }
        p.setColor(0xff286471);c.drawRect(0,703,900,1000,p);
        p.setStrokeWidth(4);
        for(int i=0;i<56;i++){
            int x=(i*167+page*41)%900,y=716+(i*73)%280;
            p.setColor(i%5==0?0xfff5c184:0xff4e8384);c.drawLine(x,y,x+45+i%7*8,y,p);
        }
        boat(c,p,260+page*107,840,page==0?1.25f:.81f,paper);
        if(page==3)boat(c,p,278,901,.68f,0xffffbc78);
        c.restore();p.setColor(ink);p.setTextSize(36);c.drawText(captions[page],60,1089,p);
        p.setTextSize(23);c.drawText("纸渡    /    短篇试读",60,1194,p);
        return b;
    }
    private static void boat(Canvas c,Paint p,int x,int y,float size,int paper){
        c.save();c.translate(x,y);c.scale(size,size);
        p.setColor(0xff173e48);c.drawOval(-166,39,167,58,p);
        p.setColor(paper);
        Path hull=new Path();hull.moveTo(-150,-34);hull.lineTo(144,-34);hull.lineTo(88,43);hull.lineTo(-77,43);c.drawPath(hull,p);
        p.setColor(0xffacccc4);
        Path sail=new Path();sail.moveTo(-76,40);sail.lineTo(3,-121);sail.lineTo(92,-34);c.drawPath(sail,p);
        p.setColor(paper);sail.reset();sail.moveTo(3,-121);sail.lineTo(3,4);sail.lineTo(92,-34);c.drawPath(sail,p);
        c.restore();
    }
}
