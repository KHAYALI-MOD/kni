package com.khayali.kni.shizuku;

interface IProxySettingsUserService {
    String getGlobal(String key);
    void putGlobal(String key, String value);
    void deleteGlobal(String key);
    void destroy() = 16777114;
}
