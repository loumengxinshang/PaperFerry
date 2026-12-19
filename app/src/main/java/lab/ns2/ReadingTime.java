package lab.ns2;

import java.time.*;
import java.util.*;
import org.json.*;
import static lab.ns2.Reading.*;
import static lab.ns2.Records.obj;

/** Phone-owned local-day intervals. One second counts at most once in a combined total. */
final class ReadingTime {
    static final int DAY=86400;
    private static final class Pulse {
        final String book,device;final long at;
        Pulse(String book,String device,long at){this.book=book;this.device=device;this.at=at;}
    }
    static final class Row {
        final String book,device;
        final LocalDate day;
        final List<int[]> spans=new ArrayList<>();
        int adjustment;
        Row(String book,String device,LocalDate day){this.book=book;this.device=device;this.day=day;}
        String id(){return book+"/"+device+"/"+day;}
        int automatic(){int n=0;for(int[] r:spans)n+=r[1]-r[0];return n;}
        int seconds(){return limit(automatic()+adjustment,0,DAY);}
        void add(int a,int b){
            if(a>=b)return;
            int i=spans.size();
            while(i>0&&spans.get(i-1)[1]>=a)i--;
            while(i<spans.size()&&spans.get(i)[0]<=b){
                int[] r=spans.remove(i);a=Math.min(a,r[0]);b=Math.max(b,r[1]);
            }
            spans.add(i,new int[]{a,b});
        }
        JSONObject json(){
            JSONArray pairs=new JSONArray();
            for(int[] r:spans){pairs.put(r[0]);pairs.put(r[1]);}
            return obj("book",book,"device",device,"day",day.toString(),"spans",pairs,"adjust",adjustment);
        }
    }
    static final class Summary {
        long today,week,month,total,phone,ns;
        int days,streak;
        LocalDate first,last;
        final int[] recent=new int[7];
        final Map<String,Long> ranking=new HashMap<>();
        JSONObject json(){
            JSONArray weekDays=new JSONArray();for(int n:recent)weekDays.put(n);
            return obj("today",today,"week",week,"month",month,"total",total,"phone",phone,"ns",ns,
                    "days",days,"streak",streak,"recent",weekDays);
        }
    }
    private final Map<String,Pulse> sessions=new HashMap<>();
    private final Map<String,Row> rows=new LinkedHashMap<>();
    private long flushedAt;
    boolean dirty;
    volatile long revision;
    volatile int pauseMinutes=5;
    private Row row(String book,String device,LocalDate day){
        Row r=new Row(book,device,day);
        return rows.computeIfAbsent(r.id(),k->r);
    }
    synchronized boolean overlapping(long now){
        int active=0;
        for(Pulse p:sessions.values())if(now>=p.at&&now-p.at<=6500&&++active>1)return true;
        return false;
    }
    synchronized boolean tracking(String session){return sessions.containsKey(session);}
    synchronized boolean beat(String session,String device,String book,long now,boolean active,long idle){
        long until=now;
        if(pauseMinutes!=0&&idle>=pauseMinutes*60000L){
            // The last poll may straddle the idle cutoff. Bill only time before it.
            until=now-Math.min(6500L,idle-pauseMinutes*60000L);
            active=false;
        }
        Pulse old=sessions.remove(session);
        if(active&&!book.isEmpty())sessions.put(session,new Pulse(book,device,now));
        if(old!=null&&now>old.at&&now-old.at<=6500){
            // Never charge a gap after sleep, disconnection or a wall-clock change.
            ZoneId zone=ZoneId.systemDefault();
            long start=old.at/1000L,end=until/1000L;
            if(start<end){
                ZonedDateTime t=Instant.ofEpochSecond(start).atZone(zone);
                int a=t.toLocalTime().toSecondOfDay(),b=a+(int)(end-start);
                row(old.book,old.device,t.toLocalDate()).add(a,Math.min(DAY,b));
                if(b>DAY)row(old.book,old.device,t.toLocalDate().plusDays(1)).add(0,b-DAY);
                dirty=true;revision++;
            }
        }
        if(flushedAt==0)flushedAt=now;
        return dirty&&(!active||now-flushedAt>=30000||now<flushedAt);
    }
    synchronized void saved(long now){dirty=false;flushedAt=now;}
    synchronized void edit(String book,String device,LocalDate day,int seconds){
        require(book.matches("[a-f0-9]{32}")&&device.matches("phone|ns")&&seconds>=-1&&seconds<=DAY
                &&!day.isAfter(LocalDate.now()),"阅读记录无效");
        Row r=row(book,device,day);
        r.adjustment=seconds<0?0:seconds-r.automatic();
        if(r.spans.isEmpty()&&r.adjustment==0)rows.remove(r.id());
        dirty=true;revision++;
    }
    synchronized List<Row> entries(String book){
        List<Row> list=new ArrayList<>();
        for(Row r:rows.values())if(book.isEmpty()||book.equals(r.book)){
            Row copy=new Row(r.book,r.device,r.day);copy.spans.addAll(r.spans);copy.adjustment=r.adjustment;list.add(copy);
        }
        list.sort((a,b)->b.day.compareTo(a.day));return list;
    }
    synchronized JSONArray export(){
        JSONArray a=new JSONArray();for(Row r:rows.values())a.put(r.json());return a;
    }
    static ReadingTime parse(JSONArray data){
        require(data!=null&&data.length()<=100000,"时间记录格式错误");
        ReadingTime result=new ReadingTime();
        for(int i=0;i<data.length();i++){
            JSONObject o=data.optJSONObject(i);
            require(o!=null&&o.optString("book").matches("[a-f0-9]{32}")&&o.optString("device").matches("phone|ns")
                    &&o.optString("day").matches("[0-9]{4}-[0-9]{2}-[0-9]{2}"),"时间记录无效");
            Row r=new Row(o.optString("book"),o.optString("device"),LocalDate.parse(o.optString("day")));
            require(result.rows.put(r.id(),r)==null,"重复时间记录");
            JSONArray a=o.optJSONArray("spans");
            require(a!=null&&a.length()%2==0&&a.length()<=DAY*2,"时间段无效");
            int last=0;
            for(int n=0;n<a.length();n+=2){
                int start=a.optInt(n,-1),end=a.optInt(n+1,-1);
                require(start>=last&&start<end&&end<=DAY&&a.optDouble(n)==start&&a.optDouble(n+1)==end,"时间段越界");
                r.add(start,end);last=end;
            }
            r.adjustment=o.optInt("adjust");
            require(o.optDouble("adjust")==r.adjustment&&r.adjustment>=-r.automatic()&&r.adjustment<=DAY,"时间调整值无效");
        }
        return result;
    }
    synchronized void replace(ReadingTime next){
        sessions.clear();applyEdit(next);
    }
    synchronized void applyEdit(ReadingTime next){
        // Manual corrections on the phone must not interrupt an active NS2 interval.
        rows.clear();rows.putAll(next.rows);dirty=false;flushedAt=0;revision++;
    }
    private static int union(List<Row> items,BitSet used){
        used.clear();int manual=0;
        for(Row r:items){
            int remaining=r.seconds();
            for(int[] span:r.spans){
                if(remaining==0)break;
                int len=Math.min(remaining,span[1]-span[0]);
                used.set(span[0],span[0]+len);remaining-=len;
            }
            // Extra manually entered time has no clock position. Count it once as additional time.
            manual=Math.min(DAY,manual+remaining);
        }
        return Math.min(DAY,used.cardinality()+manual);
    }
    synchronized Summary summary(String book,LocalDate today){
        Summary result=new Summary();
        LocalDate monday=today.minusDays(today.getDayOfWeek().getValue()-1);
        TreeMap<LocalDate,List<Row>> days=new TreeMap<>();
        for(Row r:rows.values())if((book.isEmpty()||book.equals(r.book))&&r.seconds()>0&&!r.day.isAfter(today))
            days.computeIfAbsent(r.day,k->new ArrayList<>()).add(r);
        BitSet seconds=new BitSet(DAY);
        for(Map.Entry<LocalDate,List<Row>> entry:days.entrySet()){
            LocalDate day=entry.getKey();
            int n=union(entry.getValue(),seconds);
            result.total+=n;
            if(day.equals(today))result.today=n;
            if(!day.isBefore(monday))result.week+=n;
            if(!day.isBefore(today.withDayOfMonth(1)))result.month+=n;
            int gap=(int)(today.toEpochDay()-day.toEpochDay());
            if(gap<7)result.recent[6-gap]=n;
            Map<String,List<Row>> byBook=new HashMap<>();
            List<Row> phone=new ArrayList<>(),ns=new ArrayList<>();
            for(Row r:entry.getValue()){
                (r.device.equals("phone")?phone:ns).add(r);
                byBook.computeIfAbsent(r.book,k->new ArrayList<>()).add(r);
            }
            result.phone+=union(phone,seconds);result.ns+=union(ns,seconds);
            for(Map.Entry<String,List<Row>> b:byBook.entrySet())
                result.ranking.merge(b.getKey(),(long)union(b.getValue(),seconds),Long::sum);
        }
        result.days=days.size();
        if(!days.isEmpty()){
            result.first=days.firstKey();result.last=days.lastKey();
            LocalDate tip=days.containsKey(today)?today:today.minusDays(1);
            while(days.containsKey(tip)){result.streak++;tip=tip.minusDays(1);}
        }
        return result;
    }
}
