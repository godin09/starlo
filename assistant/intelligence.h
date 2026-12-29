#pragma once
#include "grammar.h"
#include "focus.h"
namespace Drive {
inline QString describe(const QString &k,const Cockpit &c,const QJsonObject &v){
    if(k=="volume"||k=="mute"){
        const auto value=c.volume["percent"], muted=c.volume["muted"];
        if(!c.volume["available"].toBool())return "Speaker controls are unavailable.";
        if(k=="mute"){
            if(!muted.isBool())return "Mute status is unavailable.";
            return muted.toBool()?"The speaker is muted.":"The speaker is unmuted.";
        }
        if(!Native::ok(value))return "Volume is unavailable.";
        return "Volume is "+QString::number(qRound(value.toDouble()))+" percent."+
            (muted.toBool()?QString(" The speaker is muted."):QString());
    }
    if(k=="output"){
        const auto mode=c.bt["output_mode"].toString();
        if(mode=="aux")return "AUX is selected.";
        if(mode=="bluetooth"||mode=="bt")return "Bluetooth audio is selected.";
        return "Audio output is unavailable.";
    }
    if(k=="left"){
        auto pos=c.media["position_ms"], total=c.media["duration_ms"];
        if(!c.media["available"].toBool()||!Native::ok(total,86400000,1)||!Native::ok(pos,total.toDouble()))
            return "Song time is unavailable.";
        int seconds=int(std::ceil((total.toDouble()-pos.toDouble())/1000));
        QStringList units;
        if(seconds>=60)units<<QString::number(seconds/60)+(seconds/60==1?" minute":" minutes");
        if(seconds%60||!seconds)units<<QString::number(seconds%60)+(seconds%60==1?" second":" seconds");
        return units.join(" and ")+" left in this track.";
    }
    if(k=="app"){
        if(!c.ble["connected"].isBool())return "Navigation connection status is unavailable.";
        if(!c.ble["connected"].toBool())return "The navigation link is disconnected.";
        return Native::gps(c.ble,c.ble["position"].toObject())?
            "The navigation link is connected with a fresh GPS fix.":"The navigation link is connected. No fresh GPS fix yet.";
    }
    if(k=="sensor"){
        if(c.data["sensor_source"]=="ble")
            for(auto key:{"battery","battery_percent","fuel"})
                if(v.value(key).isDouble())return "I have fresh Bluetooth sensor readings.";
        return "I can’t verify fresh Bluetooth sensor readings.";
    }
    return Native::fact(k,c,v);
}
inline QString live(const QString& query,const Cockpit& car){
    auto keys=fields(query.toStdString());
    if(keys.empty())return {};
    if(car.data.isEmpty())return "Cluster backend unavailable.";
    QJsonObject values;
    for(auto key:{"battery","battery_percent","fuel"})values[key]=Native::sensor(car.data,key);
    QStringList lines;
    for(const auto& key:keys)lines<<describe(QString::fromStdString(key),car,values);
    lines.removeDuplicates();
    return lines.join(" ");
}
}
