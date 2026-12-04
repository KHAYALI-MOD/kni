package com.khayali.kni.shizuku;

interface IProxySettingsUserService {
    String getGlobal(String key) = 1;
    void putGlobal(String key, String value) = 2;
    void deleteGlobal(String key) = 3;
    // Shizuku-reserved destroy transaction. Keep this ID unchanged.
    void destroy() = 16777114;
}
