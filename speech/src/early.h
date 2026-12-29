#pragma once
// Read-only shortcuts for complete, supported questions. Never infer an action.
static bool novaFact(S text){
    static const QRegularExpression exact(R"(^(?:(?:give me |tell me |what is |what['’]s )?(?:a |the |my )?(?:driving summary|trip update|route update|audio status|battery and volume|fuel and battery voltage|speaker volume|current volume|esp32 status)|is (?:my|the) (?:speaker muted|app connected|esp32 connected)|how much of this song is left|how much time to reach|how many kilome(?:tres|ters) to go|which speaker am i using|what does gps stand for|explain why offline maps can work without mobile data)$)");
    return exact.match(cleanPhrase(text)).hasMatch();
}
