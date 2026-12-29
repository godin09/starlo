#pragma once
#include <map>
#include <string>
namespace QuickFacts {
using Dict=std::map<std::string,std::string>;
inline const Dict &forms(){
    static const Dict data=[]{
        Dict d;
        auto add=[&](const char *target,std::initializer_list<const char*> phrases){
            for(auto p:phrases)for(auto prefix:{"","please ","can you ","could you "}){
                if(*prefix && std::string(prefix)!="please " && std::string(p).rfind("tell ",0)!=0)continue;
                d.emplace(std::string(prefix)+p,target);
            }
        };
        add("what is my battery percentage",{"tell me my battery percentage","tell me the battery percentage","how much battery is left","how much battery do i have left","what is my battery percentage now","what is the current battery percentage right now"});
        add("what is my battery voltage",{"tell me my battery voltage","what is my battery voltage now"});
        add("what is my fuel level",{"how much fuel is left","how much fuel do i have left","tell me my fuel level"});
        add("where am i",{"tell me my current location","where am i right now","where am i now","what is my present location"});
        add("what is my destination",{"tell me my destination","where am i heading","where am i headed","where are we going","what is my current destination now"});
        add("what time is it",{"tell me the time","tell me the current time","what is the time now"});
        add("current volume",{"tell me the current volume","what is the volume right now","what is my volume level"});
        add("driving summary",{"give me a quick driving summary","tell me my driving summary"});
        add("how much time to reach",{"how long until we arrive","how much time is left to reach my destination","how long will it take to reach my destination"});
        add("how many kilometres to go",{"how far is my destination","how many kilometres are left","how far are we from the destination"});
        add("which speaker am i using",{"which speaker is currently in use","which speaker am i using now"});
        add("how much of this song is left",{"how much time is left in this song","how much of the song is left"});
        return d;
    }();
    return data;
}
inline std::string lookup(const std::string &s){
    auto i=forms().find(s);
    return i==forms().end()?std::string():i->second;
}
}

