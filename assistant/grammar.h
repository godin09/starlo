#pragma once
#include <map>
#include <string>
#include <vector>
#include <cmath>
#include <regex>
namespace Drive {
using std::string;
inline string knowledge(const string& q){
    if(q=="what does gps stand for" || q=="gps full form" || q=="what is the full form of gps")
        return "GPS stands for Global Positioning System.";
    static const std::regex maps(R"((explain (why|how)|how do|why do|how can|why can) offline maps (can )?work( without (mobile data|internet|the internet|a network))?)");
    if(std::regex_match(q,maps))
        return "Offline maps use map data saved on your device. GPS can locate you without mobile data, but online searches may still need a connection.";
    static const std::regex math(R"(((a trip has |i have |we have |how long (to cover |for )?)?)([0-9]{1,4}(\.[0-9]{1,2})?) (km|kilometres|kilometers)( left| remaining)? at ([0-9]{1,3}(\.[0-9]{1,2})?) (km per hour|kilometres per hour|kilometers per hour|km/h|kmph|kph)([.,]? how many minutes (remain|are left|will it take))?)");
    std::smatch m;
    if(!std::regex_match(q,m,math))return {};
    double distance=std::stod(m[4]), speed=std::stod(m[8]);
    if(!speed)return "I need a speed above zero to estimate travel time.";
    if(!distance)return "There is no distance left.";
    auto minutes=std::lround(distance*60/speed);
    if(!minutes)return "Less than a minute at that speed.";
    return "About "+std::to_string(minutes)+(minutes==1?" minute":" minutes")+" at that speed.";
}
inline int compoundVolume(const string& q){
    static const std::regex pat(R"((set|change) (the )?volume (to )?(twenty|thirty|forty|fifty|sixty|seventy|eighty|ninety)[ -](one|two|three|four|five|six|seven|eight|nine)( percent|%)?)");
    std::smatch m;
    if(!std::regex_match(q,m,pat))return -1;
    static const std::map<string,int> numbers={{"twenty",20},{"thirty",30},{"forty",40},{"fifty",50},{"sixty",60},{"seventy",70},{"eighty",80},{"ninety",90},{"one",1},{"two",2},{"three",3},{"four",4},{"five",5},{"six",6},{"seven",7},{"eight",8},{"nine",9}};
    return numbers.at(m[4].str())+numbers.at(m[5].str());
}
inline std::vector<string> fields(string q){
    static const std::regex lead(R"(^(what is |what's |what are |tell me |give me |how much is |check |and |what about )?(my |our |the )?(car |vehicle )?(current )?)");
    static const std::map<string,string> keys={
        {"volume","volume"},{"volume level","volume"},{"speaker volume","volume"},{"what volume am i at","volume"},
        {"is it muted","mute"},{"is the speaker muted","mute"},{"is my music muted","mute"},{"is my speaker muted","mute"},
        {"audio output","output"},{"speaker output","output"},{"which output am i using","output"},{"which speaker am i using","output"},
        {"is my esp32 connected","sensor"},{"is the esp32 connected","sensor"},{"esp 32 status","sensor"},{"esp32 status","sensor"},
        {"is the app connected","app"},{"is my app connected","app"},{"navigation phone status","app"},
        {"how much of this song is left","left"},{"how much time is left in this song","left"},{"song time left","left"},
        {"how long till we reach","duration"},{"how much longer till we reach","duration"},{"how much more time to reach","duration"},
        {"how much time to reach","duration"},{"how many kilometres to go","distance"},{"how many kilometers to go","distance"},
        {"battery","battery_percent"},{"battery level","battery_percent"},{"battery percentage","battery_percent"},{"fuel","fuel"},{"fuel level","fuel"},
        {"voltage","battery"},{"battery voltage","battery"},{"song","track"},{"song name","track"},{"artist","artist"},{"speed","speed"},
        {"destination","destination"},{"next turn","turn"},{"eta","eta"},{"distance left","distance"},{"time left","duration"}};
    auto clean=[](string s){return std::regex_replace(s,lead,"",std::regex_constants::format_first_only);};
    auto shortq=clean(q);
    if(shortq=="trip update"||shortq=="route update"||shortq=="trip summary")return {"distance","duration","eta","turn"};
    if(shortq=="driving summary"||shortq=="drive update")return {"battery_percent","fuel","distance","duration"};
    if(shortq=="audio status")return {"output","volume","playback"};
    std::vector<string> out;
    for(;;){
        auto i=q.find(" and ");
        auto raw=q.substr(0,i);
        auto key=keys.find(raw);
        if(key==keys.end())key=keys.find(clean(raw));
        if(key==keys.end()||out.size()==3)return {};
        out.push_back(key->second);
        if(i==string::npos)break;
        q.erase(0,i+5);
    }
    // Keep established single-field routing and its conversational context.
    if(out.size()==1 && (shortq=="time left"||shortq=="distance left"||out[0]=="battery_percent"||out[0]=="fuel"||out[0]=="battery"||out[0]=="track"||out[0]=="artist"||out[0]=="speed"||out[0]=="destination"||out[0]=="turn"||out[0]=="eta"))return {};
    return out;
}
}
