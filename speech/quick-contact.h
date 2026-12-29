#pragma once
static S route600(S text){
    text=P1::norm(text).remove(QRegularExpression("[.!?]+$"));
    static const QRegularExpression simple("^(turn (up|down) (the )?music|what song is playing)$");
    if(simple.match(text).hasMatch())return text;
    if(!P1::negative(text) && !P1::mixed(text)){
        const S q=cleanPhrase(text);
        static const QRegularExpression facts(R"(^(?:what(?:'s| is) (?:the |my )?(?:current )?(?:battery percentage|battery level|battery voltage|fuel level|time|destination|location|eta|next turn)|what time is it|where am i|where (?:am i|are we) (?:going|heading|headed)|when will (?:we|i) (?:arrive|reach|get there)|who (?:sings|sang) it|who(?:'s| is) (?:it by|singing this song)|which album is it from|what album is it on|why is my battery (?:warning on|low)|how far away is it)$)");
        if(facts.match(q).hasMatch() || asksTitle(q) || novaFact(q))return q;
        auto fact=QuickFacts::lookup(text.toStdString());
        if(!fact.empty())return S::fromStdString(fact);
        static const QRegularExpression step(R"(^(?:(?:increase|reduce|raise|lower|decrease|turn up|turn down) (?:the )?(?:volume|music)|volume (?:up|down)|make it (?:a little )?(?:louder|quieter|softer))$)");
        if(step.match(q).hasMatch() && intent(q).value("type")=="step")return q;
    }
    if(P1::mixed(text))return "BLOCK";
    if(!playback(text.toStdString()).empty())return {};
    static const QRegularExpression fragment(R"(\b(turn|turns|turned|up|down|music|volume|louder|quieter|softer)\b)");
    static const QRegularExpression compound(R"(\b(?:and|or|then|but)\b|\b(turn|music|volume)\b.*\b\1\b)");
    if(fragment.match(text).hasMatch() && (compound.match(text).hasMatch() || P1::negative(text)))
        return "BLOCK";
    if(P1::negative(text) && (P1::control(text)||P1::brainAction(text)))return "BLOCK";
    return {};
}
static void check600(){
    for(S q:{"Play music","Pause music","Stop music","Set volume to 80","Restart",
             "Call Priya","What is my battery and voltage?","Call Karthik","Open maps"})
        if(!route600(q).isEmpty())qFatal("Standard fallback check failed");
    for(S q:{"turn down music, turn down music","Don't turn down music.",
             "Turned on music and turn up music.",", and the music and turn up music",
             "turn turn music and turn up music.","turn up music then turn down music"})
        if(route600(q)!="BLOCK")qFatal("Conflict check failed");
    if(!route600("Call Ravi").isEmpty()||route600("What song is playing?")!="what song is playing"||
       intent(route600("Turn down music!")).value("delta").toInt()!=-5||
       intent(route600("Turn up music.")).value("delta").toInt()!=5)qFatal("Routing check failed");
    for(auto &item:QuickFacts::forms()){
        auto answer=route600(S::fromStdString(item.first));
        if(answer.isEmpty()||answer=="BLOCK"||!intent(answer).isEmpty()||
           !powerWord(answer).isEmpty()||!playback(answer.toStdString()).empty())qFatal("Fact routing failed");
    }
    for(S phrase:{"Who's it by?","Who sings it?","Where are we headed?","What is my battery percentage?",
                  "Which album is it from?","When will we reach?","Why is my battery warning on?"})
        if(route600(phrase)!=cleanPhrase(phrase))qFatal("Follow-up routing failed");
    for(S q:{"reduce the volume","make it a little quieter","volume down","turn down the volume"}){
        if(intent(route600(q))["delta"].toInt()!=-5)qFatal("Lower failed");
        for(S prefix:{"don't ","do not ","never ","cancel "})
            if(route600(prefix+q)!="BLOCK")qFatal("Refusal failed");
    }
    for(S q:{"increase the volume","raise the music","volume up","make it louder"})
        if(intent(route600(q))["delta"].toInt()!=5)qFatal("Raise failed");
    for(S q:{"call Karthik","dial Ravi","restart","open maps","shut down","set volume to 99","play","turn up music and call Ravi"})
        if(!route600(q).isEmpty()&&route600(q)!="BLOCK")qFatal("Unexpected shortcut");
    for(int hz:{40,1000}){
        B tone(32000,0);
        for(int i=0;i<16000;++i)qToLittleEndian<qint16>(qRound(8000*std::sin(6.283185307*hz*i/16000.)),tone.data()+2*i);
        auto filtered=brioSpeech(tone);
        int peak=0;
        for(int i=800;i<16000;++i)peak=std::max(peak,std::abs(int(qFromLittleEndian<qint16>(filtered.constData()+2*i))));
        if((hz==40&&peak>4000)||(hz==1000&&peak<7500))qFatal("Mic filter failed");
    }
    std::cout<<"COMPACT_ROUTING_AND_FILTER_PASS"<<std::endl;
    std::cout<<"FAST_ROUTING_PASS"<<std::endl;
}

static S singleText(const S& raw){
    const S text=P1::norm(raw);
    if(stopped || unclear(text))throw S("Please say that again.");
    static const QRegularExpression repeated(R"(\b([a-z]+(?: [a-z]+){1,8})[,.!? ]+\1\b)");
    static const QRegularExpression joined(R"(\b(and|or|then|but)\b)");
    const S shortcut=route600(text);
    if(shortcut=="BLOCK" || P1::mixed(text) || repeated.match(text).hasMatch() ||
       (joined.match(text).hasMatch() && P1::control(text) && !P1::question(text) && !novaFact(text)) ||
       (P1::negative(text) && playback(text.toStdString()).empty() && P1::control(text)))
        throw S("Please say one command at a time.");
    return shortcut.isEmpty()?raw:shortcut;
}
static S singleDecode(const B& wav,qint64 capture,S* original=nullptr,int shortChat=0){
    QElapsedTimer t;t.start();
    B response;
    try{
        response=run("curl",{"-q","--noproxy","*","-fsS","--connect-timeout","1","--max-time","6",
            "http://127.0.0.1:8081/inference","-F","file=@-;filename=voice.wav;type=audio/wav",
            "-F","language=en","-F","response_format=json","-F","temperature=0","-F","temperature_inc=0",
            "-F",shortChat==2?"audio_ctx=450":shortChat?"audio_ctx=320":"audio_ctx=600","-F","no_timestamps=false","-F","beam_size=1","-F","best_of=1"},7000,wav);
    }catch(S){throw S("Speech server unavailable or too slow. Please try again.");}
    const auto ms=t.elapsed();
    if(capture>=0){
        QFile f(QCoreApplication::applicationDirPath()+"/timings");
        if(f.size()<65536 && f.open(QIODevice::WriteOnly|QIODevice::Append))
            f.write("CAPTURE "+B::number(capture)+" ms SINGLE "+B::number(ms)+" ms\n");
    }
    auto text=QJsonDocument::fromJson(response).object()["text"].toString().simplified();
    text.remove(QRegularExpression(R"([\p{C}])"));
    if(capture>=0)event({{"model","Tiny"},{"decode_ms",double(ms)},{"recognized",!text.isEmpty()}});
    if(original)*original=text;
    return singleText(text);
}
static void singleChecks(){
    for(S q:{"What makes the sky blue?","Why does it rain?","Call Karthik","Open maps","Next song","Pause music",
             "What song is playing?","Turn up music","Where are we headed?","What is my battery voltage?"})
        if(cleanPhrase(singleText(q))!=cleanPhrase(q))qFatal("Transcript lost");
    for(S q:{"Don't call Karthik","Do not turn up music","Turn down music and turn up music","play and pause",
             "turn down music, turn down music","Call Sam then reboot","(wind blowing)"}){
        try{singleText(q);qFatal("Unexpected command");}catch(const S&){}
    }
    std::cout<<"SINGLE_PASS_ROUTING_OK"<<std::endl;
}
