#pragma once
#include "forms.h"
#include "intents.h"
namespace ContactReview {
// The UI always re-resolves the query against the current phone on confirmation.
// Extra spellings may only produce picker rows. Never replace the spoken name.
inline QVariantMap resolve(const QString &target,const QString &query,const QJsonObject &book){
    const auto original=lookup(target,query,book);
    if(original.contains("error") && !original.value("missing").toBool())return original;
    auto q=cleanPhrase(query);
    q.replace(QChar(0x2019),QChar(39));
    static const QRegularExpression unsafe(R"(\b(?:do|not|dont|don|never|no|stop|cancel|ignore|except|instead|and|or|call|dial|ring|restart|shutdown|reboot|delete|send|play|text|police|emergency|ambulance)\b)");
    if(unsafe.match(q).hasMatch())return {{"error","Please say one contact name."}};
    const auto k=ContactForms::key(q.toStdString());
    if(k.empty())return original;
    static const QRegularExpression valid(R"(^\+?[0-9]{7,15}$)");
    static const QRegularExpression delimiters("[ ().-]");
    QVariantList choices=original.value("choices").toList();
    if(original.contains("number"))choices.append(original);
    QSet<QString> seen;
    for(const auto &entry:choices)seen.insert(entry.toMap().value("number").toString());
    QMap<QString,QString> extra;
    for(const auto &value:book["contact_list"].toArray()){
        const auto row=value.toObject();
        auto display=row["name"].toString().simplified();
        if(display.size()>70 || display.isEmpty())continue;
        auto number=row["number"].toString().remove(delimiters);
        if(seen.contains(number)||extra.contains(number)||!valid.match(number).hasMatch())continue;
        auto tokens=display.split(' ',Qt::SkipEmptyParts);
        if(tokens.size()>1 && tokens.first().size()==1)tokens.removeFirst();
        QString prefix;
        for(int i=0;i<tokens.size() && i<3;i++){
            prefix+=tokens.at(i);
            if(k==ContactForms::key(prefix.toStdString())){extra.insert(number,display);break;}
        }
    }
    if(extra.isEmpty())return original;
    for(auto it=extra.cbegin();it!=extra.cend();++it)
        choices.append(QVariantMap{{"name",it.value()},{"number",it.key()},{"suggestion",true}});
    return {{"choices",choices}};
}
}
