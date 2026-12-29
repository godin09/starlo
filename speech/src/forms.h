#pragma once
#include <algorithm>
#include <string>
#include <vector>
namespace ContactForms {
using std::string;
inline string key(string name) {
    if(name.size()>70)return {};
    string joined;
    for(unsigned char c:name){
        if(c>='A'&&c<='Z')c+='a'-'A';
        if(c==' '||c=='-'||c=='.')continue;
        if(c<'a'||c>'z')return {};
        joined+=c;
    }
    if(joined.size()<5)return {};
    static const std::vector<std::vector<string>> groups={
        {"karthik","karthick","kartik","karthic","cartic","carthick","karthek","kartic","carthik","carthic","kartick"},
        {"srinivas","sreenivas","srinivaas","sreenivaas"},
        {"pradeep","pradip"},{"deepak","dipak"},{"ganesh","ganeshh"},
        {"mohammed","mohammad","muhammad","muhammed"},
        {"shreya","sreya","shreyaa"},{"suresh","sureshh"},
        {"harish","hareesh"},{"dinesh","dineshh"},
        {"vignesh","vigneshh"},{"sathish","satish","sateesh"},
        {"keerthana","kirthana","keertana"},
        {"aravind","aravindh","arvind"},{"sangeetha","sangita","sangeeta"},
        {"aishwarya","aishwaria","aiswarya"},{"lakshmi","laxmi"},
        {"vaishnavi","vaishnavee"},{"kavitha","kavita"},{"sudheer","sudhir"}
    };
    for(const auto& row:groups)
        if(std::find(row.begin(),row.end(),joined)!=row.end())return row[0];
    return joined;
}
}
