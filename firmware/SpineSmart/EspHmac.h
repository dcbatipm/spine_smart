#pragma once
#include <mbedtls/md.h>
#include "SecureCommands.h"
// ESP-IDF mbedTLS adapter. Not attached to the BLE sketch yet.
inline bool espHmacSha256(const uint8_t* key, size_t keyLen, const uint8_t* msg, size_t msgLen, uint8_t out[32]) {
  const mbedtls_md_info_t* info=mbedtls_md_info_from_type(MBEDTLS_MD_SHA256);
  return info && mbedtls_md_hmac(info,key,keyLen,msg,msgLen,out)==0;
}
