#pragma once
#include <QtCore>

inline QString cleanPhrase(QString s) {
    return s.toCaseFolded().simplified().remove(QRegularExpression("[.!?]+$"))
        .remove(QRegularExpression("^(?:(?:can|could|would) you |please )+"))
        .remove(QRegularExpression(",? please$")).trimmed();
}

inline QJsonObject intent(QString transcript) {
    auto q=cleanPhrase(transcript);
    static const QRegularExpression music(R"(^(increase|raise|lower|decrease|reduce|turn up|turn down) (?:the |my )?(music|audio|speaker)$)");
    auto change=music.match(q);
    if(change.hasMatch())q=change.captured(1)+" volume";
    static const QRegularExpression relative(R"(^make (?:the |my )?(?:music|sound|audio|volume|it) (?:a (?:little|bit) )?(louder|quieter|softer)$)");
    auto rel=relative.match(q);
    if(rel.hasMatch())q=rel.captured(1);
    q.replace(QRegularExpression(R"(^place a call to )"),"call ");
    // Only the observed fused utterance can open a lookup. Never auto-dial.
    if(q=="calcartic" || q=="callcartic") q="call cartic";
    static const QRegularExpression level(R"(^(?:(increase|raise|decrease|reduce|lower|turn up|turn down) (?:the |my )?(?:(?:music|speaker|audio) )?(?:volume|sound)|(?:turn )?(?:the |my )?(?:(?:music|speaker|audio) )?(?:volume|sound) (up|down)|(?:make it )?(louder|quieter|softer)|turn (?:it|the music) (up|down))$)");
    const auto m=level.match(q);
    if(m.hasMatch()){
        const QString d=m.capturedTexts().mid(1).join("");
        const bool up=QStringList{"increase","raise","turn up","up","louder"}.contains(d);
        return {{"type","step"},{"delta",up?5:-5}};
    }
    static const QRegularExpression dial(R"(^(?:call|dial|ring|make a call to) ([\p{L}\p{M}][\p{L}\p{M} .’'-]{0,69})$)");
    auto c=dial.match(q);
    if(c.hasMatch() && !QRegularExpression(R"(\b(?:and|or|cancel|history|log|logs|settings|status|duration|audio|mode|don't|do not)\b)").match(c.captured(1)).hasMatch())
        return {{"type","lookup"},{"name",c.captured(1)}};
    return {};
}

#include "variant.h"
inline names::Words words(QString text){
 text=text.toCaseFolded().normalized(QString::NormalizationForm_C).simplified();
 text.remove(QRegularExpression(R"([.'’-])"));
 auto parts=text.split(' ',Qt::SkipEmptyParts);
 if(!parts.isEmpty() && parts.first()=="cartic")parts.first()="kartik";
 names::Words out;
 for(auto part:parts)out.push_back(part.toStdString());
 return out;
}
inline QVariantMap lookup(const QString &target,const QString &query,const QJsonObject &book){
    auto dev=QRegularExpression("dev_([a-fA-F0-9]{2}(?:_[a-fA-F0-9]{2}){5})$").match(target);
    if(!dev.hasMatch() || dev.captured(1).replace('_',':').compare(book["mac"].toString(),Qt::CaseInsensitive))
        return {{"error","Refresh Contacts for the connected phone."}};

    auto key=words(query);
    if(key.empty())return {{"error","Please say a contact name."}};
    QMap<QString,QPair<int,QString>> hits;
    for(auto row:book["contact_list"].toArray()){
        auto entry=row.toObject();
        auto label=entry["name"].toString().simplified();
        auto number=entry["number"].toString().remove(QRegularExpression("[ ().-]"));
        if(!QRegularExpression(R"(^\+?[0-9]{7,15}$)").match(number).hasMatch())continue;
        int rank=names::rankName(key,words(label));
        if(rank==99)continue;
        if(!hits.contains(number)||rank<hits.value(number).first)
            hits.insert(number,qMakePair(rank,label));
    }
    if(hits.isEmpty())return {{"error","No match. Try the saved full name."},{"missing",true}};
    if(hits.size()==1)return {{"number",hits.firstKey()},{"name",hits.first().second},{"suggestion",hits.first().first>=2}};
    QVariantList choices;
    for(int rank=0;rank<=4;++rank){
        for(auto it=hits.cbegin();it!=hits.cend();++it){
            if(it.value().first!=rank)continue;
            choices.append(QVariantMap{{"name",it.value().second},{"number",it.key()},{"suggestion",rank>=3}});
        }
    }
    return {{"choices",choices}};
}
