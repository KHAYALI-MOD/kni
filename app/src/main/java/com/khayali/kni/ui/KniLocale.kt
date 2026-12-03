package com.khayali.kni.ui

import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import java.util.Locale
import com.khayali.kni.R

object KniLocale {
    const val LANGUAGE_ENGLISH = "en"
    const val LANGUAGE_ARABIC = "ar"
    private const val PREFS = "kni_language_preferences"
    private const val KEY_LANGUAGE = "app_language"

    fun currentLanguage(context: Context): String {
        if (Build.VERSION.SDK_INT >= 33) {
            val locales = context.getSystemService(LocaleManager::class.java).applicationLocales
            if (!locales.isEmpty) {
                val systemChoice = locales[0]?.language
                if (systemChoice == LANGUAGE_ARABIC || systemChoice == LANGUAGE_ENGLISH) {
                    return systemChoice
                }
            }
        }
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_LANGUAGE, LANGUAGE_ENGLISH)
            ?.takeIf { it == LANGUAGE_ARABIC || it == LANGUAGE_ENGLISH }
            ?: LANGUAGE_ENGLISH
    }

    fun wrap(base: Context): Context {
        val language = currentLanguage(base)
        val locale = Locale.forLanguageTag(language)
        Locale.setDefault(locale)
        val configuration = Configuration(base.resources.configuration).apply {
            setLocale(locale)
            setLayoutDirection(locale)
        }
        return base.createConfigurationContext(configuration)
    }

    fun setLanguage(context: Context, language: String) {
        require(language == LANGUAGE_ARABIC || language == LANGUAGE_ENGLISH) {
            "Unsupported KNI language: $language"
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_LANGUAGE, language)
            .apply()

        if (Build.VERSION.SDK_INT >= 33) {
            val manager = context.getSystemService(LocaleManager::class.java)
            manager.applicationLocales = LocaleList.forLanguageTags(language)
        } else if (context is KniActivity) {
            context.recreate()
        }
    }
}

object KniText {
    private val resources = mapOf(
        "Requests" to R.string.nav_requests,
        "Toolbox" to R.string.nav_toolbox,
        "Config" to R.string.nav_config,
        "Settings" to R.string.nav_settings,
        "⚜  KHAYALI NETWORK INSPECTOR" to R.string.app_title,
        "Phase 4B · Requests + Host Override + DNS + Proxy / VPN Capture" to R.string.phase_subtitle,
        "PROXY STATUS" to R.string.proxy_status,
        "START PROXY" to R.string.start_proxy,
        "STOP" to R.string.stop,
        "HTTP Proxy: 127.0.0.1:8080\\nSOCKS5 Proxy: 127.0.0.1:1080 (TCP + UDP ASSOCIATE)\\nConfigure each client to use one of these listeners. Direct sockets that bypass both proxies are not captured." to R.string.proxy_listener_description,
        "OPEN DNS CONFIGURATION CENTER" to R.string.open_dns_center,
        "OPEN VPN CAPTURE MODE (SEPARATE VPN)" to R.string.open_vpn_capture,
        "COMPOSE HTTP REQUEST" to R.string.compose_http_request,
        "HOSTNAME → IP OVERRIDE" to R.string.host_override,
        "Hostname / wildcard · api.example.com or *.example.com" to R.string.hostname_hint,
        "Preferred numeric IPv4/IPv6 · 192.0.2.10" to R.string.preferred_ip_hint,
        "Backup IPs (comma-separated) · 192.0.2.11, 2001:db8::2" to R.string.backup_ips_hint,
        "Port (optional; blank = all ports) · 443" to R.string.port_hint,
        "Expires in minutes (blank = permanent) · 60" to R.string.expiry_hint,
        "Remark (optional) · Optional note" to R.string.remark_hint,
        "Try backup IPs automatically if preferred IP fails" to R.string.failover_checkbox,
        "SAVE / UPDATE HOST MAPPING" to R.string.save_host_mapping,
        "DATABASE BACKUP / RESTORE" to R.string.database_backup,
        "EXPORT BACKUP" to R.string.export_backup,
        "IMPORT BACKUP" to R.string.import_backup,
        "CAPTURED TRAFFIC" to R.string.captured_traffic,
        "URL, Host, IP, Method, Protocol · Search stored traffic" to R.string.traffic_search_hint,
        "SEARCH" to R.string.search,
        "CLEAR" to R.string.clear,
        "SHOW FAVORITES ONLY" to R.string.show_favorites,
        "SHOW ALL TRAFFIC" to R.string.show_all_traffic,
        "No favorite traffic records yet." to R.string.no_favorites,
        "No traffic captured yet. Configure a client to use 127.0.0.1:8080." to R.string.no_traffic,
        "FAVORITE" to R.string.favorite,
        "UNFAVORITE" to R.string.unfavorite,
        "REMARK" to R.string.remark,
        "COPY" to R.string.copy,
        "DELETE" to R.string.delete,
        "REPEAT" to R.string.repeat,
        "REPEAT+" to R.string.repeat_plus,
        "⚜  TOOLBOX" to R.string.toolbox_title,
        "Local utilities and protocol test clients" to R.string.toolbox_subtitle,
        "REQUEST" to R.string.toolbox_request,
        "HTTP" to R.string.http,
        "Compose and send HTTP/1.1 through KNI DNS and Host Override" to R.string.http_description,
        "WebSocket" to R.string.websocket,
        "Connect to ws:// or wss://, send frames and inspect received messages" to R.string.websocket_description,
        "JavaScript" to R.string.javascript,
        "Run a local JavaScript snippet in an isolated WebView page" to R.string.javascript_description,
        "Replay Tasks" to R.string.replay_tasks,
        "Repeat a composed HTTP request with a bounded count and interval" to R.string.replay_description,
        "VIEW" to R.string.view,
        "JSON / XML" to R.string.json_xml,
        "Format, validate and inspect structured text" to R.string.json_xml_description,
        "Text Diff" to R.string.text_diff,
        "Compare two text blocks line by line" to R.string.text_diff_description,
        "Text Editor" to R.string.text_editor,
        "Edit, transform and copy text without changing captured traffic" to R.string.text_editor_description,
        "ENCODE" to R.string.encode,
        "URL / Base64 / Unicode" to R.string.url_base64_unicode,
        "Encode and decode common text representations" to R.string.encoding_description,
        "MD5" to R.string.md5,
        "Calculate an MD5 digest for compatibility checks" to R.string.md5_description,
        "Cipher / AES-GCM" to R.string.cipher_aes,
        "Encrypt and decrypt text using a passphrase and authenticated AES-GCM" to R.string.aes_description,
        "OTHER" to R.string.other,
        "Timestamp" to R.string.timestamp,
        "Convert Unix timestamps and local date/time" to R.string.timestamp_description,
        "Certificate Extract / CA Hash" to R.string.certificate_tools,
        "Parse a PEM or DER certificate, inspect it and export PEM" to R.string.certificate_description,
        "RegExp" to R.string.regexp,
        "Test a regular expression and inspect all matches" to R.string.regexp_description,
        "QR Code" to R.string.qr_code,
        "Generate a QR image from text or a URL" to R.string.qr_description,
        "CONFIG" to R.string.config_title,
        "Traffic organization, routing rules and execution controls" to R.string.config_subtitle,
        "TRAFFIC" to R.string.traffic_group,
        "Favorites" to R.string.favorites,
        "Saved traffic records retained by KNI" to R.string.favorites_description,
        "History" to R.string.history,
        "Browse captured traffic and request details" to R.string.history_description,
        "HOSTS & ROUTING" to R.string.hosts_routing,
        "Hosts" to R.string.hosts,
        "Exact and wildcard Hostname → IP mappings with preferred/backup addresses" to R.string.hosts_description,
        "Request Map" to R.string.request_map,
        "URL/host request mapping rules" to R.string.request_map_description,
        "REQUEST CONTROL" to R.string.request_control,
        "Request Block" to R.string.request_block,
        "Block matching requests before upstream forwarding" to R.string.request_block_description,
        "Request Rewrite" to R.string.request_rewrite,
        "Modify matching request/response fields" to R.string.request_rewrite_description,
        "Request Crypto" to R.string.request_crypto,
        "AES-GCM, Base64 and text cryptography utilities" to R.string.request_crypto_description,
        "AUTOMATION" to R.string.automation,
        "Scripts" to R.string.scripts,
        "Local JavaScript scratch runner; persistent traffic hooks are not wired yet" to R.string.scripts_description,
        "Breakpoints" to R.string.breakpoints,
        "Pause live requests and resume/modify them" to R.string.breakpoints_description,
        "Network Throttling" to R.string.network_throttling,
        "Latency and bandwidth profiles for proxied streams" to R.string.throttling_description,
        "Environment Variables" to R.string.environment_variables,
        "Local {{variable}} values used by Compose and Repeat" to R.string.environment_variables_description,
        "DNS & VPN" to R.string.dns_vpn,
        "DNS Configuration" to R.string.dns_configuration,
        "DNS profiles, cache and query history" to R.string.dns_configuration_description,
        "VPN Capture" to R.string.vpn_capture,
        "Optional separate VPN mode; it replaces the currently active VPN" to R.string.vpn_capture_description,
        "NOT IMPLEMENTED" to R.string.not_implemented,
        "SETTINGS" to R.string.settings_title,
        "Application behavior and network architecture" to R.string.settings_subtitle,
        "PROXY MODE" to R.string.proxy_mode,
        "VPN CAPTURE" to R.string.vpn_capture_group,
        "TOOLS & DATA" to R.string.tools_data,
        "BUILD" to R.string.build,
        "Local processing · inputs remain on this device" to R.string.local_processing,
        "INPUT" to R.string.input,
        "SECOND INPUT" to R.string.second_input,
        "PASSPHRASE" to R.string.passphrase,
        "RUN TOOL" to R.string.run_tool,
        "RESULT" to R.string.result,
        "SAVE" to R.string.save,
        "JSON Format" to R.string.json_format,
        "XML Format" to R.string.xml_format,
        "Line Diff" to R.string.line_diff,
        "URL Encode" to R.string.url_encode,
        "URL Decode" to R.string.url_decode,
        "Base64 Encode" to R.string.base64_encode,
        "Base64 Decode" to R.string.base64_decode,
        "Unicode Encode" to R.string.unicode_encode,
        "Unicode Decode" to R.string.unicode_decode,
        "AES-GCM Encrypt" to R.string.aes_encrypt,
        "AES-GCM Decrypt" to R.string.aes_decrypt,
        "Unix Timestamp" to R.string.unix_timestamp,
        "Certificate Extract" to R.string.certificate_extract,
        "CA Subject Hash" to R.string.ca_subject_hash,
        "Regular Expression" to R.string.regular_expression,
        "JAVASCRIPT RUNNER" to R.string.javascript_runner,
        "Not connected." to R.string.not_connected,
        "CONNECT" to R.string.connect,
        "DISCONNECT" to R.string.disconnect,
        "SEND TEXT" to R.string.send_text,
        "SEND BASE64 BINARY" to R.string.send_binary,
        "CLEAR LOG" to R.string.clear_log,
        "REPLAY TASKS" to R.string.replay_tasks,
        "START REPLAY TASK" to R.string.start_replay,
        "STOP TASK" to R.string.stop_task,
        "ENVIRONMENT VARIABLES" to R.string.environment_variables,
        "SAVED VARIABLES" to R.string.saved_variables,
        "SUMMARY" to R.string.summary,
        "REQUEST" to R.string.request,
        "RESPONSE" to R.string.response,
        "COOKIES" to R.string.cookies,
        "TLS / CERT" to R.string.tls_certificate,
        "OVERVIEW" to R.string.overview,
        "HEADERS" to R.string.headers,
        "BODY" to R.string.body,
        "HEX" to R.string.hex,
        "JSON" to R.string.json,
        "RAW" to R.string.raw,
        "STATUS" to R.string.status,
        "Status code" to R.string.status_code,
        "Protocol" to R.string.protocol,
        "Method" to R.string.method,
        "Duration" to R.string.duration,
        "Request size" to R.string.request_size,
        "Response size" to R.string.response_size,
        "Remote address" to R.string.remote_address,
        "Remote port" to R.string.remote_port,
        "Resolution source" to R.string.resolution_source,
        "Request time" to R.string.request_time,
        "Host" to R.string.host,
        "URL" to R.string.url,
        "QUERY PARAMETERS" to R.string.query_parameters,
        "REQUEST / RESPONSE COOKIES" to R.string.request_response_cookies,
        "TLS / SERVER CERTIFICATE" to R.string.tls_server_certificate,
        "REQUEST EDITING" to R.string.request_editing,
        "Copy traffic data" to R.string.copy_traffic_data,
        "Only applications or clients that actually send connections to the HTTP or SOCKS5 listener are captured. A native socket that bypasses both proxies is outside Proxy Mode." to R.string.proxy_socks5_explanation,
        "SOCKS5 records TCP/UDP metadata and bounded raw byte previews. TLS payloads remain encrypted; plaintext requires a supported TLS interception path and client trust in the KNI CA. WebSocket frames inside encrypted WSS are not decoded by raw SOCKS capture." to R.string.proxy_tls_capture_note,
        "To keep the VPNIFY U.S. exit route, VPNIFY must route the KNI application itself through its tunnel. KNI does not change VPNIFY, Android global proxy, Private DNS or Wi-Fi DNS. Verify the public egress IP while Proxy Mode is running." to R.string.proxy_vpnify_route_note,
        "Local utilities and protocol test clients" to R.string.toolbox_subtitle,
        "Application behavior and network architecture" to R.string.settings_behavior,
        "KNI Proxy listens on 127.0.0.1:8080 for HTTP requests and HTTPS CONNECT tunnels. SOCKS5 listens on 127.0.0.1:1080 for arbitrary TCP streams and UDP ASSOCIATE datagrams. If port 1080 is occupied, KNI selects an available loopback port and displays it on the Requests screen." to R.string.proxy_mode_explanation,
        "KNI does not edit VPNIFY, the Android global proxy, Private DNS or Wi-Fi DNS." to R.string.proxy_mode_no_system_changes,
        "VPN Capture uses Android VpnService and takes the single VPN slot for this user/profile. Starting it stops the active VPN service, including VPNIFY. Its current upstream sockets use the physical underlay to avoid a TUN loop; therefore this mode does not retain the U.S. egress identity provided by VPNIFY." to R.string.vpn_capture_explanation,
        "Full-device capture through the existing VPNIFY tunnel requires an integration or tunnel-chaining endpoint supplied by that VPN provider, or a KNI-owned tunnel with an equivalent server profile. A second VpnService cannot run beside VPNIFY." to R.string.vpn_capture_chain_requirement,
        "Manage KNI DNS profiles" to R.string.manage_dns_profiles,
        "Configure optional separate capture" to R.string.configure_vpn_capture,
        "HTTP, WebSocket, formatters and encoders" to R.string.toolbox_summary,
        "DNS CONFIGURATION CENTER" to R.string.dns_screen_title,
        "DNS profiles used by KNI outbound Proxy requests only. Android Private DNS, Wi-Fi DNS and VPNIFY are not changed." to R.string.dns_screen_description,
        "PROFILE EDITOR" to R.string.profile_editor,
        "Profile name" to R.string.profile_name,
        "Server IP / hostname" to R.string.server_ip_hostname,
        "DoH HTTPS URL" to R.string.doh_https_url,
        "TLS hostname / SNI" to R.string.tls_hostname_sni,
        "Bootstrap IPs (numeric only)" to R.string.bootstrap_ips,
        "Timeout ms" to R.string.timeout_ms,
        "Retries 0–5" to R.string.retries_count,
        "Notes" to R.string.notes,
        "Fail over to next enabled resolver" to R.string.failover_next,
        "Strict mode: never fall back to another profile" to R.string.strict_mode,
        "Request DNSSEC DO bit (AD is informational, not cryptographic validation)" to R.string.dnssec_do,
        "Profile enabled" to R.string.profile_enabled,
        "PRIMARY / BACKUP PROFILES" to R.string.primary_backup_profiles,
        "DNS LOOKUP" to R.string.dns_lookup,
        "QUERY ACTIVE PROFILE" to R.string.query_active_profile,
        "RESOLVE A + AAAA" to R.string.resolve_a_aaaa,
        "No DNS query yet." to R.string.no_dns_query,
        "DNS HISTORY / CACHE" to R.string.dns_history_cache,
        "FLUSH CACHE" to R.string.flush_cache,
        "CLEAR HISTORY" to R.string.clear_history,
        "Available transports: System, UDP, TCP, DoT and DoH (RFC 8484). DoQ is hidden until a real QUIC transport is integrated. DNSSEC currently sends DO and records AD; signatures are not validated cryptographically." to R.string.dns_transports_note,
        "VPN CAPTURE MODE" to R.string.vpn_capture_title,
        "Separate Android VPN mode · Phase 4B PCAP" to R.string.vpn_capture_subtitle,
        "IMPORTANT: Android normally allows one active VPN per user/profile. Starting KNI VPN Capture replaces the active VPN service, including VPNIFY. KNI does not modify VPNIFY settings and cannot promise simultaneous operation. Stopping KNI does not guarantee that Android automatically reconnects the previous VPN." to R.string.vpn_capture_warning,
        "VPN Capture currently records TCP/UDP L4 flow metadata and bounded payload previews. Optional native PCAP records raw IPv4/IPv6 packets at the TUN boundary in both directions. Per-flow app attribution and TLS decryption/HTTP parsing are not included yet." to R.string.vpn_capture_scope,
        "Checking capture state…" to R.string.checking_capture_state,
        "CHOOSE APPS" to R.string.choose_apps,
        "Record raw IPv4/IPv6 packets to PCAP (maximum 128 MiB)" to R.string.pcap_toggle,
        "PCAP is captured at the native TUN input/output boundary before TCP/UDP flows are reconstructed. It contains raw IP packets, not decrypted HTTPS payloads." to R.string.pcap_explanation,
        "EXPORT LAST PCAP" to R.string.export_last_pcap,
        "START VPN CAPTURE" to R.string.start_vpn_capture,
        "STOP KNI VPN CAPTURE" to R.string.stop_vpn_capture,
        "REFRESH STATUS" to R.string.refresh_status,
        "No launchable applications were found" to R.string.no_launchable_apps,
        "Capture only selected apps" to R.string.capture_selected_apps,
        "DONE" to R.string.done,
        "CLEAR — ALL APPS" to R.string.clear_all_apps,
        "Application filter: all apps except KNI" to R.string.app_filter_all,
        "Start KNI VPN Capture?" to R.string.start_capture_dialog_title,
        "CANCEL" to R.string.cancel,
        "I UNDERSTAND — CONTINUE" to R.string.continue_ack,
        "Network Diagnostics" to R.string.network_diagnostics,
        "NETWORK DIAGNOSTICS" to R.string.network_diagnostics_title,
        "Inspect the Android default network and test the public exit IP through each KNI proxy listener." to R.string.network_diagnostics_subtitle,
        "ACTIVE ANDROID NETWORK" to R.string.active_network,
        "KNI PROXY LISTENERS" to R.string.proxy_listener_status,
        "PUBLIC EGRESS TEST" to R.string.public_egress_test,
        "INTERPRETATION" to R.string.egress_interpretation,
        "Transport" to R.string.network_transport,
        "VPN transport" to R.string.vpn_transport,
        "Internet validation" to R.string.internet_validation,
        "DNS servers" to R.string.dns_servers,
        "HTTP proxy" to R.string.http_proxy_label,
        "SOCKS5 proxy" to R.string.socks5_proxy_label,
        "RUNNING" to R.string.running,
        "STOPPED" to R.string.stopped,
        "Each test sends one HTTPS request through the selected local proxy to ipwho.is. The service receives the public exit IP and estimates its country and network provider. Nothing is sent until you press a test button." to R.string.proxy_egress_privacy,
        "TEST HTTP PROXY EGRESS" to R.string.test_http_egress,
        "TEST SOCKS5 PROXY EGRESS" to R.string.test_socks5_egress,
        "Not tested" to R.string.not_tested,
        "No active default network." to R.string.no_active_network,
        "Testing selected proxy egress…" to R.string.testing_proxy_egress,
        "Start Proxy Mode first from the Requests screen." to R.string.start_proxy_first,
        "Proxy listener port is invalid." to R.string.proxy_port_invalid,
        "HTTP proxy egress" to R.string.http_proxy_egress,
        "SOCKS5 proxy egress" to R.string.socks5_proxy_egress,
        "Public IP" to R.string.public_ip,
        "Country" to R.string.country,
        "Country code" to R.string.country_code,
        "Region" to R.string.region,
        "City" to R.string.city,
        "ISP / organization" to R.string.isp_organization,
        "VPN detected by lookup service" to R.string.vpn_detected,
        "US country code observed for this proxy request." to R.string.us_egress_detected,
        "This proxy request did not report a US country code." to R.string.non_us_egress,
        "Egress test failed" to R.string.egress_test_failed,
        "Not available" to R.string.not_available,
        "Validated" to R.string.validated,
        "Not validated" to R.string.not_validated,
        "Unknown" to R.string.unknown,
        "Error" to R.string.error,
        "SOCKS5 error" to R.string.socks5_error,
        "A VPN transport flag does not identify the VPN provider. Compare the country code returned through HTTP and SOCKS5 while VPNIFY is connected. US confirms the country reported for that specific proxy request; it does not prove the VPN provider name. City-level geolocation and VPN-detection labels are database estimates." to R.string.egress_result_note,
        "Yes" to R.string.yes,
        "No" to R.string.no,
        "Inspect the active VPN route and verify HTTP / SOCKS5 public egress" to R.string.network_diagnostics_config_description,
        "Language preference saved." to R.string.language_saved
    )

    fun tr(context: Context, value: String): String {
        val resourceId = resources[value] ?: return value
        return context.getString(resourceId)
    }
}
