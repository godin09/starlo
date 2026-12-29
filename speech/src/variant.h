#pragma once
#include <algorithm>
#include <string>
#include <vector>
#include <set>
namespace names {
using namespace std;
inline bool latin(const string& a){
 return !a.empty() && a.find_first_not_of("abcdefghijklmnopqrstuvwxyz")==string::npos;
}
// One alternate spelling, never arbitrary edit distance or substring search.
inline bool nearWord(const string&a,const string&b){
 if(!latin(a)||!latin(b)||a.size()<5||b.size()<5||a.size()>70||b.size()>70)return false;
 for(auto pair:vector<pair<string,string>>{{"ee","i"},{"ee","e"},{"aa","a"},{"oo","u"},{"th","t"},{"dh","d"},{"sh","s"},{"v","w"},{"ck","k"},{"ph","f"}}){
  for(int pass=0;pass<2;++pass){
   for(size_t i=a.find(pair.first);i!=string::npos;i=a.find(pair.first,i+1)){
    if(string(a).replace(i,pair.first.size(),pair.second)==b)return true;
   }
   swap(pair.first,pair.second);
  }
 }
 return false;
}
using Words=vector<string>;
struct Row{Words name;string id;};
struct Match{string id,kind;};
inline Match match(const Words&q,const vector<Row>&rows){
 if(q.empty()||q.front().empty())return {"","none"};
 set<string> hits;bool exact=false;
 for(const auto&r:rows){
  if(r.name.empty()||(q.size()!=1 && q.size()!=r.name.size()))continue;
  int changes=0;
  for(size_t i=0;i<q.size();++i){
   if(q[i]==r.name[i])continue;
   if(!nearWord(q[i],r.name[i])){changes=2;break;}
   ++changes;
  }
  if(changes<=1){hits.insert(r.id);exact|=changes==0;}
 }
 if(hits.size()!=1)return {"",hits.empty()?"none":"ambiguous"};
 return {*hits.begin(),exact?"exact":"suggestion"};
}
}
namespace names {
inline int rankName(const Words& q,const Words& saved){
 if(q.empty()||saved.empty()||q.front().empty())return 99;
 if(q==saved)return 0;
 if(q.size()==1 && q[0]==saved[0])return 1;
 if(q.size()==1 && q[0].size()>=4)
  for(size_t i=1;i<saved.size();i++)if(saved[i]==q[0])return 2;
 if(q.size()>1 && q.size()<saved.size() && std::equal(q.begin(),q.end(),saved.begin()))return 2;
 if((q.size()==2 && q[0].size()>=2 && q[1].size()>=2 && latin(q[0]) && latin(q[1]) && q[0]+q[1]==saved[0]) ||
    (q.size()==1 && saved.size()>=2 && saved[0].size()>=2 && saved[1].size()>=2 && latin(q[0]) && saved[0]+saved[1]==q[0]))return 3;
 if(!match(q,{{saved,"ok"}}).id.empty())return 4;
 return 99;
}
}
