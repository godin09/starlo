#pragma once
#include "india.h"
#include <cmath>
#include <QTextStream>
namespace Native {
using O=QJsonObject;
using S=QString;
using V=QJsonValue;
inline bool ok(V v,double max=100,double min=0){return v.isDouble()&&v.toDouble()>=min&&v.toDouble()<=max;}
inline S label(V v){
    S x=v.toString().trimmed();
    return x.size()<=120&&!matches(x,R"([\p{C}])")?x:S{};
}
inline V sensor(const O& d,S k){
    V n=d[k];
    if(!d["sensor_valid"].toBool()||d["sensor_source"]=="none"||
       (k=="battery_percent"&&d["sensor_source"]=="serial")||!ok(n,k=="battery"?19:100))return V();
    for(S p:QStringList{"sensor",k}){
        for(S s:{"_valid","_fresh"})if(d.contains(p+s)&&!d[p+s].toBool())return V();
        if(d.contains(p+"_age_ms")&&!ok(d[p+"_age_ms"],1999))return V();
        V t=d[p+"_timestamp_ms"];
        if(!t.isUndefined()&&(!ok(t,1e16,1)||!ok(d["timestamp_ms"],t.toDouble()+1999,t.toDouble())))return V();
    }
    return n;
}
inline S dist(V v){
    if(!ok(v,1e8))return {};
    return v.toDouble()<1000?S::number(v.toDouble(),'f',0)+" metres":S::number(v.toDouble()/1000,'f',1)+" kilometres";
}
inline bool gps(const O& b,const O& p){
    return b["connected"].toBool()&&b["position_valid"].toBool()&&ok(p["latitude"],90,-90)&&ok(p["longitude"],180,-180)
        &&(!b.contains("position_age_ms")||ok(b["position_age_ms"],4999));
}
inline S local(const O& b,S kind){
    const O p=b["position"].toObject();
    if(!gps(b,p)||!ok(p["accuracy_m"]))return {};
    QFile file(qEnvironmentVariable("VISTEON_PLACES","places.csv"));
    if(file.size()>2000000||!file.open(QFile::ReadOnly))return {};
    QTextStream in(&file);
    auto csv=[](S line){
        QStringList row; S field; bool quoted=false;
        for(int i=0;i<line.size();++i){
            auto c=line[i];
            if(c=='"'){
                if(quoted&&i+1<line.size()&&line[i+1]=='"'){field+=c;++i;}
                else quoted=!quoted;
            }else if(c==','&&!quoted){row<<field;field.clear();}
            else field+=c;
        }
        return quoted?QStringList{}:row<<field;
    };
    auto header=csv(in.readLine());
    QMap<QPair<int,S>,bool> found;
    while(!in.atEnd()){
        auto row=csv(in.readLine());
        auto get=[&](S k){return row.value(header.indexOf(k)).trimmed();};
        if(get("kind")!=kind)continue;
        bool x,y;double a=get("latitude").toDouble(&x),l=get("longitude").toDouble(&y);
        S name=label(get("name"));
        if(!x||!y||!ok(a,90,-90)||!ok(l,180,-180)||name.isEmpty()||name.size()>80)continue;
        constexpr double rad=0.017453292519943295;
        double lat=p["latitude"].toDouble(),lon=p["longitude"].toDouble();
        double h=pow(sin((lat-a)*rad/2),2)+cos(lat*rad)*cos(a*rad)*pow(sin((lon-l)*rad/2),2);
        double m=12742000*asin(sqrt(std::min(1.,h)));
        double r=kind=="school"?3000:get("radius_m").toDouble();
        if(r>0&&r<=3000&&m+p["accuracy_m"].toDouble()<=r)found[{qRound(m),name}]=true;
    }
    QStringList rows;
    for(auto item:found.keys()){
        if(kind=="area"){if(!rows.contains(item.second))rows<<item.second;}
        else if(rows.size()<3)rows<<item.second+", about "+S::number(item.first)+" metres";
    }
    if(kind=="area")return rows.size()==1?rows.first():S();
    return rows.isEmpty()?S():"Within three kilometres, straight line: "+rows.join(". ")+". Say find followed by the school name for phone search.";
}
// A route endpoint is never a live fix. Keep the two lookups independent.
inline QJsonArray endpoint(const O& d){
    const auto b=d["ble"].toObject(),n=b["navigation"].toObject(),r=d["route_update"].toObject();
    const S id=n["route_id"].toString();
    if(id.isEmpty()||!b["connected"].toBool()||!b["navigation_ready"].toBool()||
       !b["navigation_valid"].toBool()||!n["active"].toBool()||
       !b["route_ready"].toBool()||b["route_id"]!=id||r["route_id"]!=id||
       (b.contains("navigation_age_ms")&&!ok(b["navigation_age_ms"],4999)))return {};
    const auto points=r["points"].toArray();
    if(points.size()<2)return {};
    auto last=points.last().toArray();
    if(last.size()!=2||!ok(last.at(0),90,-90)||!ok(last.at(1),180,-180))return {};
    return last;
}
// RouteLabel.wire on Android encodes a complete, bounded UTF-8 name.
inline S tripName(const O& b){
    const O nav=b["navigation"].toObject();
    const S id=nav["route_id"].toString();
    if(!b["connected"].toBool()||!b["navigation_valid"].toBool()||
       !b["navigation_ready"].toBool()||!nav["active"].toBool()||id.size()>120||
       (b.contains("navigation_age_ms")&&!ok(b["navigation_age_ms"],4999))||
       (b["route_ready"].toBool()&&b["route_id"]!=id))return {};
    static const QRegularExpression format(R"(^vc-[a-z0-9]+-[0-9]+~n1~([a-zA-Z0-9_-]+)\z)");
    auto match=format.match(id);
    if(!match.hasMatch())return {};
    const auto token=match.captured(1).toLatin1();
    auto bytes=QByteArray::fromBase64(token,QByteArray::Base64UrlEncoding|QByteArray::AbortOnBase64DecodingErrors);
    if(bytes.isEmpty()||bytes.toBase64(QByteArray::Base64UrlEncoding|QByteArray::OmitTrailingEquals)!=token)return {};
    S text=S::fromUtf8(bytes);
    if(text.toUtf8()!=bytes||matches(text,R"([<>\p{C}\p{Zl}\p{Zp}])"))return {};
    return label(text);
}
inline S fact(S k,const Cockpit& c,const O& values){
    const O b=c.ble,p=b["position"].toObject(),n=b["navigation"].toObject(),m=c.media;
    if(values.contains(k)){
        V v=values[k];
        if(!v.isDouble())return S(k=="fuel"?"Fuel level":k=="battery"?"Battery voltage":"Battery percentage")+" is unavailable right now.";
        if(k=="battery")return v.toDouble()? "Battery voltage is "+S::number(v.toDouble())+" volts.":S("The voltage reading is zero. Please verify the reading.");
        return (k=="fuel"?"Fuel is at ":"Your battery is at ")+S::number(v.toDouble())+" percent.";
    }
    if(QStringList{"track","artist","album","progress","playback"}.contains(k)){
        if(!m["available"].toBool())return "Phone media is unavailable.";
        if(k=="progress"){
            V v=m["position_ms"],t=m["duration_ms"];
            auto fmt=[](int ms){return S("%1:%2").arg(ms/60000).arg(ms/1000%60,2,10,QChar('0'));};
            return ok(t,86400000,1)&&ok(v,t.toDouble())?fmt(v.toInt())+" of "+fmt(t.toInt())+".":S("Playback time is unavailable.");
        }
        S s=label(m[k=="track"?"title":k]);
        if(s.isEmpty())return S(k=="track"?"Song title":k=="artist"?"Artist":k=="album"?"Album":"Playback status")+" is unavailable.";
        return (k=="playback"?"Playback is "+s.toLower():s.remove(QRegularExpression("[.]+$")))+".";
    }
    if(QStringList{"area","coordinates","speed","heading","accuracy"}.contains(k)){
        if(!gps(b,p))return "I don’t have a fresh GPS position. Check the phone app.";
        if(k=="area"){
            S a=label(p["locality"]);if(a.isEmpty())a=label(p["area_name"]);if(a.isEmpty())a=local(b,"area");
            if(!a.isEmpty())return "You’re in "+a+".";
            if(!ok(p["accuracy_m"]))return "GPS accuracy is too low or missing. Would you like the coordinates?";
            S near=indiaNear(p["latitude"].toDouble(),p["longitude"].toDouble(),p["accuracy_m"].toDouble());
            return near.isEmpty()?S("No mapped locality within five kilometres. Would you like the coordinates?"):near;
        }
        if(k=="coordinates")return S("Latitude %1, longitude %2.").arg(p["latitude"].toDouble(),0,'f',5).arg(p["longitude"].toDouble(),0,'f',5);
        V v=p[k=="speed"?"speed_kmh":k=="heading"?"heading":"accuracy_m"];
        return "GPS "+k+" is "+(ok(v,k=="speed"?1000:k=="heading"?360:100000)?S::number(v.toDouble())+(k=="speed"?" kilometres per hour.":k=="heading"?" degrees.":" metres."):S("unavailable."));
    }
    S id=label(n["route_id"]);
    if(!b["connected"].toBool()||!b["navigation_valid"].toBool()||!b["navigation_ready"].toBool()||!n["active"].toBool()||id.isEmpty()||
       (b.contains("navigation_age_ms")&&!ok(b["navigation_age_ms"],4999)))return "I don’t have fresh guidance for an active route.";
    if(k=="destination"){
        S name=tripName(b);
        if(name.isEmpty())name=label(n["destination_name"]);
        if(name.isEmpty()&&c.destination["route_id"]==id&&!c.destination["busy"].toBool())name=label(c.destination["destination_name"]);
        if(!name.isEmpty())return "You’re headed to "+name+".";
        auto end=endpoint(c.data);
        if(!end.isEmpty()){
            S area=indiaNear(end[0].toDouble(),end[1].toDouble(),0,true);
            if(!area.isEmpty())return area;
        }
        S remaining=dist(n["remaining_m"]);
        return remaining.isEmpty()?S("I can’t verify the destination. Check your active route on the map."):
            "I can’t verify the destination name. You have "+remaining+" to go.";
    }
    if(k=="turn"){
        S turn=label(n["maneuver"]).replace('_',' '),street=label(n["street"]),d=dist(n["distance_m"]);
        if(turn.isEmpty())return "The next turn is unavailable.";
        turn[0]=turn[0].toUpper();
        if(!street.isEmpty())turn+=" onto "+street;
        if(!d.isEmpty())turn+=" in "+d;
        return turn+".";
    }
    if(k=="distance"){S d=dist(n["remaining_m"]);return d.isEmpty()?S("Remaining distance is unavailable."):d+" to go.";}
    V sec=n["remaining_time_s"];if(!ok(sec,1e8))return "Remaining time is unavailable.";
    auto time=QTime::fromString(c.data["clock"].toString(),"HH:mm:ss");
    if(k=="eta"&&time.isValid())return "Estimated arrival is "+time.addSecs(int(sec.toDouble())).toString("HH:mm")+" by the Pi clock.";
    int mins=ceil(sec.toDouble()/60);
    return S::number(mins)+(mins==1?" minute remaining.":" minutes remaining.");
}
inline O route(S q,const Cockpit& c,const S& prev,const O& values){
    q.replace("’","'");
    q.remove(QRegularExpression("^(?:(?:hey visteon|please|could you|can you|would you|kindly|tell me|show me)[, ]+)+"));
    auto has=[&](S pat){return matches(q,"\\b(?:"+pat+")\\b");};
    auto say=[](S s,S context={}){return O{{"text",s},{"context",context}};};
    if(has("^do not|^don't|^never|^cancel|^ignore|^no"))return say("No action requested.");
    if(has("^fine")){
        if(!matches(q,"^fine (nearby |near by |the nearest )(schools?|hospitals?|pharmacies|petrol (pumps?|stations?|bunks?)|restaurants?|hotels?|colleges?|atms?)$"))
            return say("Did you mean a place search? Say find nearby followed by a place type.");
        q="find "+q.mid(5).replace("near by ","nearby ");
    }
    if(matches(q,"^(take me there|navigate there|go there|start that route)$")){
        return say("Please choose a numbered result on the map so I can confirm the destination.");
    }
    if(matches(q,"^(find|find nearby|nearby|search|search nearby|find near me|navigate to)$"))return say("What kind of place should I search for?");
    if(matches(q,"^(find |search for |navigate to |take me to |directions to )")&&!matches(q,"^find ((my |our )?(current )?(location|position|coordinates)$|contact )")){
        if(has("and then|and call|and restart|and dial|and reboot"))return say("Please ask for one action at a time.");
        if(matches(q,"^(find|search for) (nearby schools?|near by schools?|(the )?nearest schools?|schools? near me)$")){
            S rows=local(c.ble,"school"); if(!rows.isEmpty())return say(rows);
        }
        if(!c.ble["connected"].toBool()||!c.destination["available"].toBool())return say("Place search needs the connected navigation phone and its app.");
        if(c.destination["busy"].toBool())return say("The phone is busy. Try the search again shortly.");
        return {{"search",q}};
    }
    if(matches(q,R"(^(call|look up|dial|ring|find contact|open|switch|start|choose|select|set|turn on|turn off|mute|unmute|play|skip|next song|next track|previous|pause|resume|go back|change|enable|stop|show (the )?(battery|maps?)$)\b)"))return {};
    if(matches(q,"^(hi|hello|hey)$"))return say("Hello. How can I help?");
    if(matches(q,"^(thanks|thank you)$"))return say("You’re welcome.");
    const bool mediaTopic=matches(prev,"^(track|artist|album|playback|progress)(,(track|artist|album|playback|progress))*$");
    if(matches(q,"^(who('s| is) (it|that) by|who (sings|sang) it|who('s| is) the artist on it)$")){
        if(!mediaTopic)return say("Do you mean the artist of the current song?");
        q="artist";
    }
    if(matches(q,"^(who('s| is) (singing|performing) (this|that)( song| track)?|who (sang|sings) this( song| track)?|who('s| is) this (song|track) by)$"))q="artist";
    if(mediaTopic&&matches(q,"^(which album is it from|and the album|what album is it on)$"))q="album";
    if(matches(q,"^(where (am i|are we) (going|heading|headed)( to)?|what('s| is) our final stop)$"))q="destination";
    if(matches(q,"^(when (will|do) (i|we) (reach|arrive|get there)|what time (will|do) (we|i) reach)$"))q="eta";
    if(matches(q,"^(why (is|am i seeing|do i have) (my |the |a )?battery( voltage)? (warning|alert|light)( on| showing| lit)?|why is (my |the )?battery( voltage)? (so )?low|battery warning)$")||
       (prev=="battery_warning"&&matches(q,"^(again|refresh|repeat|and now|how about now|what about it|say that again|what about now)$"))){
        const auto volts=values["battery"],percent=values["battery_percent"];
        S answer;
        if(!volts.isDouble())answer="I don’t have a current voltage reading.";
        else if(volts.toDouble()==0)answer="The sensor reports zero volts. Please check the reading.";
        else answer="The sensor reports "+S::number(volts.toDouble())+" volts.";
        if(percent.isDouble())answer+=" Charge is "+S::number(percent.toDouble())+" percent.";
        return say(answer+" I can’t verify the cause of the warning from these readings.","battery_warning");
    }
    bool trip=matches(prev,"^(destination|turn|distance|duration|eta)$");
    if(!trip&&matches(q,"^(how far|how far is it|how long|how long will it take)$"))return say("Do you mean the distance or time left on your route?");
    if(has("phone battery|battery of (my |the )?phone|mobile battery|phone.s battery"))return say("I can’t see the phone’s battery level.");
    if(matches(q,"^(what is (a|an|the capital of) |who invented |define |what does .* stand for|how does .* work)")||has("overview|summary|everything|system check|cluster status|dashboard status|trip report|mileage|fuel range|how far can i drive|rpm|tyre|tire|coolant|odometer"))return {};
    if(has("battery|voltage|fuel|petrol")&&has("song|music|speaker|volume|clock|ram|memory|cpu")&&has("and"))return {};
    if(trip&&matches(q,"^(how far away is it|how far away|how far is that|and the distance|how much further)$"))q="how far";
    if(trip&&matches(q,"^(and the time|and how long|how much longer|how many minutes)$"))q="how long";
    QStringList keys;
    if(!prev.isEmpty()&&matches(q,"^(again|refresh|repeat|and now|how about now|what about it|say that again|what about now)$"))keys=prev.split(',');
    else if(prev=="offer"&&matches(q,"^(yes|yes please|sure|give them|go ahead)$"))keys<<"coordinates";
    else if(prev.startsWith("battery")&&matches(q,"^(percentage|and percentage|what about percentage|how much charge)$"))keys<<"battery_percent";
    else if(!prev.isEmpty()&&matches(q,"^(why|why is that)$"))return say("I can report what the cluster sends, but I can’t determine the cause.");
    else{
        if(!has("why|playback details|cannot hear|can.t hear|no sound|no music|not playing|overview|details|summary|volume|output|speaker|connected|bluetooth")){
            if(has("artist|singer|who sings|who is singing|who sang|who.s singing|who performs|who is this by"))keys<<"artist";
            if(has("album"))keys<<"album";
            if(has("playback time|song duration|track duration|how far into|song progress|how much .*played|time stamp|timestamp|progress"))keys<<"progress";
            if(has("paused|playback status|playing or paused|^is (the )?(music|song|track|it) playing"))keys<<"playback";
            if(has("song|track|music|what.?s playing|what is playing|listening to|what.s on now")&&(keys.isEmpty()||has("title|song and|track and|song name")))keys.prepend("track");
        }
        if(keys.isEmpty()||has("battery|fuel|destination|next turn")){
            if(has("battery|charge|state of charge|soc")&&(!has("voltage|volts?")||has("percentage|percent|level|charge")))keys<<"battery_percent";
            if(has("voltage|volts?"))keys<<"battery";
            if(has("fuel|petrol|diesel|tank"))keys<<"fuel";
            if(has("coordinates|latitude|longitude|co ordinates|co-ordinates"))keys<<"coordinates";
            if(!has("heading to|heading towards")){
                if(has("speed|how fast"))keys<<"speed";
                if(has("heading|bearing"))keys<<"heading";
                if(has("accuracy"))keys<<"accuracy";
            }
            if(has("where am i|where are we|where i am now|where exactly are we|where do i stand|what county am i in|which county am i in|where are we right now|what place am i in|where exactly am i|location|locality|area|current position|which city|what city|where i am|where we are")&&!has("going|headed|heading|destination|navigating|driving to")&&!matches(keys.join(","),"speed|heading|accuracy|coordinates"))keys<<"area";
            if(has("next turn|next street|maneuver|manoeuvre|next instruction|turn next|next direction|which way .*turn|where .*turn"))keys<<"turn";
            if(has("distance|how far|kilometres left|kilometers left")&&!keys.contains("turn"))keys<<"distance";
            if(has("eta|arrival|arrive|when .*reach|when .*get there|reach time|what time .*reach|what time .*get there"))keys<<"eta";
            else if(has("how long|remaining time|time remaining|time left")&&(trip||has("destination|route|trip|left|remaining|reach|get there|journey")))keys<<"duration";
            if(has("destination|route endpoint|end of my route|where to$|where .*going|where .*headed|where .*taking me|where .*taking us|where .*travelling to|where .*traveling to|where .*going to|where .*heading|where .*navigating|where .*driving to|route ends?|final stop")&&(!matches(keys.join(","),"distance|turn|eta|duration")||has("destination and|destination name and")))keys<<"destination";
        }
    }
    if(keys.isEmpty())return {};
    keys.replaceInStrings("offer","area");
    QStringList lines;for(auto k:keys)lines<<fact(k,c,values);
    lines.removeDuplicates();
    return say(lines.join(" "),keys.join(",")=="area"&&lines.first().endsWith('?')?"offer":keys.join(","));
}
}
inline QJsonObject focused(const QString& q,const Cockpit& car,const QString& previous){
    QJsonObject values;
    for(auto k:{"battery","battery_percent","fuel"})values[k]=Native::sensor(car.data,k);
    auto out=Native::route(q,car,previous,values);out["sensors"]=values;return out;
}
