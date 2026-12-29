#pragma once
#include <regex>
#include <string>
inline std::string playback(const std::string &phrase) {
    static const std::regex r(R"(^(?:(?:please|can you|could you|would you|hey visteon) )*(play|pause|stop|resume|skip|next|previous|go back)(?: (?:the |this )?(?:music|song|track|playback|it))?(?: please)?[?.!]*$)");
    std::smatch m;
    if (phrase.size()>160 || !std::regex_match(phrase,m,r)) return {};
    if (m[1]=="play" || m[1]=="resume") return "Play";
    if (m[1]=="pause" || m[1]=="stop") return "Pause";
    if (m[1]=="skip" || m[1]=="next") return "Next";
    return "Previous";
}
