#pragma once
#include <cstddef>
#include <cstdint>
#include <cstring>

// Injection permits testing against both host crypto and ESP-IDF mbedTLS.
using SecureHmac = bool (*)(const uint8_t*, size_t, const uint8_t*, size_t, uint8_t[32]);
enum class SecureResult { Ok, NotReady, BadFrame, Replay, BadMac, CryptoError };

class SecureCommands {
 public:
  static constexpr size_t KeyLen=32, NonceLen=16, PrefixLen=5, TagLen=12, FrameLen=17, SettingsFrameLen=19;
  explicit SecureCommands(SecureHmac hmac): hmac_(hmac) {}
  ~SecureCommands() { erase(key_, KeyLen); erase(nonce_, NonceLen); erase(previous_, NonceLen); }
  SecureCommands(const SecureCommands&) = delete;
  SecureCommands& operator=(const SecureCommands&) = delete;

  bool setKey(const uint8_t* key, size_t len) {
    closeSession(); erase(key_, KeyLen); hasKey_=false;
    if (!key || len != KeyLen || allZero(key,len) || !hmac_) return false;
    std::memcpy(key_,key,KeyLen); hasKey_=true; return true;
  }
  bool beginSession(const uint8_t* nonce, size_t len) {
    closeSession();
    // Caller must supply a fresh cryptographic random nonce, e.g. esp_fill_random.
    if (!hasKey_ || !nonce || len!=NonceLen || allZero(nonce,len) ||
        (hadPrevious_ && equal(nonce, previous_, NonceLen))) return false;
    std::memcpy(nonce_,nonce,NonceLen); std::memcpy(previous_,nonce,NonceLen);
    hadPrevious_=true; active_=true; return true;
  }
  void closeSession() { active_=false; lastCounter_=0; erase(nonce_,NonceLen); }

  // Packet: command | big-endian counter | [whole degrees, seconds for command 4]
  //         | first 12 bytes HMAC-SHA256(key, domain || nonce || preceding bytes).
  // The caller executes commands ONLY after Ok, on the main loop, for the same
  // live connection/session. Never queue a pre-authorized item across reconnects.
  SecureResult verify(const uint8_t* packet,size_t len) {
    if (!hasKey_ || !active_) return SecureResult::NotReady;
    if (!packet || (len!=FrameLen && len!=SettingsFrameLen) || packet[0]<1 || packet[0]>4 ||
        len!=(packet[0]==4?SettingsFrameLen:FrameLen)) return SecureResult::BadFrame;
    const size_t prefix=len-TagLen;
    const uint32_t seq=(uint32_t(packet[1])<<24)|(uint32_t(packet[2])<<16)|
                       (uint32_t(packet[3])<<8)|uint32_t(packet[4]);
    if (seq==0 || seq<=lastCounter_) return SecureResult::Replay;
    static const uint8_t domain[]={'S','p','i','n','e','S','m','a','r','t','-','c','m','d','-','v','1'};
    uint8_t msg[sizeof(domain)+NonceLen+SettingsFrameLen-TagLen], digest[32];
    std::memcpy(msg,domain,sizeof(domain));
    std::memcpy(msg+sizeof(domain),nonce_,NonceLen);
    std::memcpy(msg+sizeof(domain)+NonceLen,packet,prefix);
    if (!hmac_(key_,KeyLen,msg,sizeof(domain)+NonceLen+prefix,digest)) {erase(digest,sizeof(digest));return SecureResult::CryptoError;}
    const bool valid=equal(digest,packet+prefix,TagLen);
    erase(digest,sizeof(digest)); erase(msg,sizeof(msg));
    if (!valid) return SecureResult::BadMac;
    lastCounter_=seq; return SecureResult::Ok;
  }
 private:
  static bool allZero(const uint8_t* p,size_t n) {uint8_t v=0;for(size_t i=0;i<n;i++)v|=p[i];return v==0;}
  static bool equal(const uint8_t* a,const uint8_t* b,size_t n) {uint8_t v=0;for(size_t i=0;i<n;i++)v|=a[i]^b[i];return v==0;}
  static void erase(uint8_t* p,size_t n) {volatile uint8_t* q=p;while(n--)*q++=0;}
  SecureHmac hmac_; uint8_t key_[KeyLen]={}, nonce_[NonceLen]={}, previous_[NonceLen]={};
  uint32_t lastCounter_=0; bool hasKey_=false, active_=false, hadPrevious_=false;
};
