#pragma once
#include <QtCore>
#include <algorithm>
#include <cmath>
namespace City {
inline QString key(QString s){
    return s.toCaseFolded().normalized(QString::NormalizationForm_D)
        .remove(QRegularExpression("[\\x{0300}-\\x{036f}]"))
        .replace(QRegularExpression("[^\\p{L}\\p{N}]+")," ").simplified();
}
struct Entry {QString name,kind,normalized,keywords; double lat,lon;};
inline QList<Entry> load(const QString &file){
    QFile in(file);
    QList<Entry> data;
    if(!in.open(QIODevice::ReadOnly)||in.size()>8000000)return data;
    auto rows=QJsonDocument::fromJson(in.readAll()).array();
    for(auto v:rows){
        auto a=v.toArray();
        if(a.size()!=4||!a[2].isDouble()||!a[3].isDouble())continue;
        QString n=a[0].toString(),k=a[1].toString(),extra;
        if(n.isEmpty()||std::abs(a[2].toDouble())>90||std::abs(a[3].toDouble())>180)continue;
        if(k=="fuel")extra=" petrol pump gas station diesel";
        if(k=="station")extra=" railway station train";
        if(k=="hospital")extra=" hospitals";
        if(k=="mall")extra=" shopping";
        data.append(Entry{n,k,key(n),key(n+" "+k+extra),a[2].toDouble(),a[3].toDouble()});
    }
    return data;
}
inline QVariantList find(const QList<Entry>& data,QString input,double lat,double lon){
    auto q=key(input);
    if(q.size()<2||q.size()>96)return {};
    auto words=q.split(' ',Qt::SkipEmptyParts);
    struct Hit{const Entry* item;int rank;double metres;};
    QList<Hit> found;
    const bool gps=std::abs(lat)<=90&&std::abs(lon)<=180;
    for(const auto &e:data){
        if(!std::all_of(words.begin(),words.end(),[&](const QString& w){return e.keywords.contains(w);}))continue;
        int rank=e.normalized==q?0:e.normalized.startsWith(q)?1:e.normalized.contains(q)?2:3;
        double m=-1;
        if(gps){
            double r=0.017453292519943295;
            double a=std::pow(std::sin((lat-e.lat)*r/2),2)+std::cos(lat*r)*std::cos(e.lat*r)*std::pow(std::sin((lon-e.lon)*r/2),2);
            m=12742000*std::asin(std::sqrt(std::clamp(a,0.,1.)));
        }
        found.append(Hit{&e,rank,m});
    }
    std::stable_sort(found.begin(),found.end(),[](auto a,auto b){
        return a.rank!=b.rank?a.rank<b.rank:a.metres<b.metres;
    });
    QVariantList results;
    for(auto hit:found){
        const auto &e=*hit.item;
        QString label=e.name+" · "+e.kind;
        if(gps)label=QString::number(hit.metres/1000.,'f',1)+" km · "+label;
        results.append(QVariantMap{{"label",label},{"name",e.name},{"lat",e.lat},{"lon",e.lon}});
        if(results.size()==30)break;
    }
    return results;
}
}
