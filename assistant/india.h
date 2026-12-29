#pragma once
#include <QtEndian>
#include <QCoreApplication>
#include <QFile>
#include <cmath>

// India grid of 0.1 degree cells. Only read offsets and rows around the fix.
inline QString indiaNear(double lat,double lon,double accuracy,bool endpoint=false) {
    if(!(lat>=5 && lat<39 && lon>=67 && lon<99 && accuracy>=0 && accuracy<=100))return {};
    QFile f(QCoreApplication::applicationDirPath()+"/india.bin");
    constexpr int cols=320, rows=340, base=8+4*(cols*rows+1);
    if(!f.open(QIODevice::ReadOnly)||f.read(8)!="VAREA001"||f.size()<base)return {};
    const int y=int(lat*10)-50,x=int(lon*10)-670;
    double best=5000-accuracy;
    QString name;
    constexpr double rad=0.017453292519943295;
    for(int i=qMax(0,y-1);i<=qMin(rows-1,y+1);++i){
        int left=qMax(0,x-1),right=qMin(cols-1,x+1);
        auto offset=[&](int col)->qint64{
            if(!f.seek(8+4*(i*cols+col)))return -1;
            auto word=f.read(4);
            return word.size()==4?qint64(qFromLittleEndian<quint32>(word.constData())):-1;
        };
        auto a=offset(left),b=offset(right+1);
        if(a<0||b<a||b-a>2000000||base+b>f.size()||!f.seek(base+a))return {};
        auto bytes=f.read(b-a);
        if(bytes.size()!=b-a)return {};
        for(qsizetype j=0;j<bytes.size();){
            if(j+9>bytes.size())return {};
            auto row=bytes.constData()+j;
            double la=qFromLittleEndian<qint32>(row)/100000.,lo=qFromLittleEndian<qint32>(row+4)/100000.;
            int len=quint8(row[8]);
            j+=9+len;
            if(!len||len>100||j>bytes.size())return {};
            double h=std::pow(std::sin((la-lat)*rad/2),2)+std::cos(la*rad)*std::cos(lat*rad)*std::pow(std::sin((lo-lon)*rad/2),2);
            double m=12742000*std::asin(std::sqrt(std::min(1.,h)));
            if(m<best){best=m;name=QString::fromLatin1(row+9,len);}
        }
    }
    if(name.isEmpty())return {};
    if(endpoint)return "Your route ends near "+name+".";
    if(best<250)return "You’re near "+name+".";
    QString distance=best<1000?QString::number(qRound(best/100)*100)+" metres":QString::number(best/1000,'f',1)+" kilometres";
    return "You’re about "+distance+" from "+name+" in a straight line.";
}
