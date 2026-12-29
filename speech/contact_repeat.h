// Recovery for a rejected Whisper loop. This path can only suggest a name to the UI.
// Use the whole transcript. Never extract a command substring from an utterance.
namespace RepeatContact {
static S candidate(const S& raw){
    if(unclear(raw) || P1::negative(raw) || P1::mixed(raw))return {};
    const S q=P1::norm(raw);
    // At least two complete identical units. Whisper sometimes ends on a bare verb.
    static const QRegularExpression loop(R"(^(call|called) ([a-z]{3,36})(?:[ ,.!]+\1 \2)+(?:[ ,.!]+\1)?[.!]*$)");
    const auto hit=loop.match(q);
    const S name=hit.captured(2);
    static const QRegularExpression veto(R"(^(and|then|but|called|please|anyone|someone|nobody|help|police|ambulance|emergency|history|logs|again|back|last|who|what|why|when|where|wrong|never|twice|decline|reject|cancel|abort|delete|text|message|contacts|settings|music|audio|sound|maps|navigation)$)");
    if(!hit.hasMatch() || P1::control(name) || veto.match(name).hasMatch())return {};
    if(intent("call "+name).value("type")!="lookup")return {};
    return name;
}
static QJsonObject preview(const S& name,const S& target,const QJsonObject& book){
    if(name.isEmpty() || target.isEmpty())return {};
    const auto result=ContactReview::resolve(target,name,book);
    if(result.contains("error") || result.contains("choices") || result.value("number").toString().isEmpty())return {};
    // Even when the normal matcher would suggest similar spellings, require an exact token.
    const auto tokens=P1::norm(result.value("name").toString()).split(QRegularExpression("[^a-z]+"),Qt::SkipEmptyParts);
    if(!tokens.contains(name))return {};
    return {{"type","lookup"},{"name",name},{"heard","Possible match - "+name}};
}
static QJsonObject fromRecording(const S& raw,const Audio& clip){
    // Both clips already passed the live capture checks. Only recover a short utterance.
    if(stopped || clip.ms<=0 || clip.ms>4000 || !clip.gated.startsWith("RIFF"))return {};
    const auto name=candidate(raw);
    if(name.isEmpty())return {};
    const S target=qEnvironmentVariable("VISTEON_DIAL_TARGET");
    const S runtime=qEnvironmentVariable("XDG_RUNTIME_DIR");
    if(target.isEmpty() || runtime.isEmpty())return {};
    QFile file(runtime+"/visteon-pbap/phonebook.json");
    if(!file.open(QIODevice::ReadOnly) || file.size()>4000000)return {};
    return preview(name,target,QJsonDocument::fromJson(file.readAll()).object());
}
static void checks(){
    const S target="/hfp/dev_00_00_00_00_00_01";
    const S trace="called dictator called dictator called dictator called dictator called dictator called dictator called";
    QJsonArray rows{QJsonObject{{"name","Dictator"},{"number","5550100"}}};
    QJsonObject book{{"mac","00:00:00:00:00:01"},{"contact_list",rows}};
    bool rejected=false;
    try{ singleText(trace); }catch(const S&){ rejected=true; }
    const auto a=preview(candidate(trace),target,book);
    if(!rejected || a["type"]!="lookup" || a["name"]!="dictator" || a.contains("number") ||
       candidate("Call Ravi, call Ravi.")!="ravi" ||
       !preview(candidate(trace),target+"2",book).isEmpty() ||
       !preview(candidate("called theta called theta"),target,book).isEmpty())qFatal("Contact replay failed");
    for(S s:{"called dictator","called theta","call dictator","called dictator called ravi",
             "call dictator and call dictator","don't call dictator call dictator","do not call dictator call dictator",
             "call dictator call dictator cancel","call dictator call dictator then reboot",
             "call volume call volume","call emergency call emergency","call dictator call dictator call someone",
             "turn down music turn down music","call dictator call dictator not","call dictator call dictator and"})
        if(!candidate(s).isEmpty())qFatal("Unsafe transcript recovery");
    rows.append(QJsonObject{{"name","Dictator"},{"number","5550101"}});
    book["contact_list"]=rows;
    if(!preview(candidate(trace),target,book).isEmpty())qFatal("Ambiguity not rejected");
    std::cout<<"CONTACT_LOOP_REPLAY_PASS"<<std::endl;
}
}
