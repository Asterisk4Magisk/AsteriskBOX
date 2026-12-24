// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package features.settings

import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import app.R
import app.modes.RunModeBpf2Socks
import app.modes.RunModeEbpf
import app.modes.RunModeTun
import app.modes.RunModeTun2Socks
import app.modes.RunModeVpnService
import app.modes.isRootRunMode
import app.modes.supportsRootDeepSleep
import app.modes.supportsRootEbpfMatcher
import app.modes.usesRootSocksBridge
import system.AndroidLauncherIcon
import ui.components.IconAccent
import ui.icons.AsteriskIcons as Icons

internal data class SettingsSearchEntry(
    val title: String,
    val parent: String,
    val icon: ImageVector,
    val accent: IconAccent,
    val onClick: () -> Unit,
)

internal fun filterSettingsSearchEntries(
    entries: List<SettingsSearchEntry>,
    query: String,
): List<SettingsSearchEntry> = entries.filter { matchesSettingsQuery(it.title, it.parent, query) }

private fun Int.showsTunSettings(): Boolean =
    this == RunModeVpnService || this == RunModeTun || this == RunModeTun2Socks

@Composable
internal fun settingsTopLevelSearchItems(
    runMode: Int,
    enableIpv6: Boolean,
    enableRootEbpfRules: Boolean,
    enableLocalDns: Boolean,
    snifferSummary: String,
    localProxySummary: String,
    tunSummary: String,
    tunBypassRuleSetsSummary: String,
    externalInterfacesSummary: String,
    ignoredInterfacesSummary: String,
    privateAddressesSummary: String,
): List<SettingsSearchItem> {
    val showEbpfOptions = runMode == RunModeEbpf
    val useTunSharedNetwork = showEbpfOptions || runMode == RunModeTun
    return listOfNotNull(
        SettingsSearchItem(
            SettingsSectionId.Privacy,
            stringResource(R.string.settings_hide_recent_tasks),
            stringResource(R.string.settings_hide_recent_tasks_summary),
        ),
        SettingsSearchItem(
            SettingsSectionId.Privacy,
            stringResource(R.string.settings_allow_screenshots),
            stringResource(R.string.settings_allow_screenshots_summary),
        ),
        if (AndroidLauncherIcon.isSupported) {
            SettingsSearchItem(
                SettingsSectionId.Privacy,
                stringResource(R.string.settings_hide_launcher_icon),
                stringResource(R.string.settings_hide_launcher_icon_summary, AndroidLauncherIcon.DIAL_CODE),
            )
        } else {
            null
        },
        SettingsSearchItem(
            SettingsSectionId.Apps,
            stringResource(R.string.settings_personalization),
            stringResource(R.string.settings_personalization_summary),
        ),
        SettingsSearchItem(
            SettingsSectionId.Apps,
            stringResource(R.string.settings_language),
        ),
        SettingsSearchItem(
            SettingsSectionId.Core,
            stringResource(R.string.settings_resource_management),
            stringResource(R.string.settings_resource_management_summary),
        ),
        SettingsSearchItem(
            SettingsSectionId.Core,
            stringResource(R.string.proxy_app_list_title),
            stringResource(R.string.settings_app_management_summary),
        ),
        SettingsSearchItem(
            SettingsSectionId.Core,
            stringResource(R.string.settings_dns_management),
            stringResource(R.string.settings_dns_summary),
        ),
        SettingsSearchItem(SettingsSectionId.Core, stringResource(R.string.settings_sniffer), snifferSummary),
        SettingsSearchItem(
            SettingsSectionId.Core,
            stringResource(R.string.settings_outbound_management),
            stringResource(R.string.settings_outbound_management_summary),
        ),
        SettingsSearchItem(
            SettingsSectionId.Core,
            stringResource(R.string.settings_endpoint_management),
            stringResource(R.string.settings_endpoint_management_summary),
        ),
        SettingsSearchItem(
            SettingsSectionId.Core,
            stringResource(R.string.settings_selector_management),
            stringResource(R.string.settings_selector_management_summary),
        ),
        SettingsSearchItem(
            SettingsSectionId.Core,
            stringResource(R.string.settings_routing_management),
            stringResource(R.string.settings_routing_management_summary),
        ),
        SettingsSearchItem(
            SettingsSectionId.Core,
            stringResource(R.string.connection_test_settings_title),
            stringResource(R.string.connection_test_settings_summary),
        ),
        SettingsSearchItem(
            SettingsSectionId.Core,
            stringResource(R.string.settings_log_level),
        ),
        SettingsSearchItem(
            SettingsSectionId.Advanced,
            stringResource(R.string.settings_broadcast_control),
            stringResource(R.string.settings_broadcast_control_summary),
        ),
        SettingsSearchItem(
            SettingsSectionId.Advanced,
            stringResource(R.string.common_ipv6),
            stringResource(R.string.settings_ipv6_summary),
        ),
        if (enableIpv6) SettingsSearchItem(
            SettingsSectionId.Advanced,
            stringResource(R.string.settings_ipv6_prefer),
            stringResource(R.string.settings_ipv6_prefer_summary),
        ) else null,
        SettingsSearchItem(
            SettingsSectionId.Advanced,
            stringResource(R.string.settings_plugins),
            stringResource(R.string.settings_plugins_summary),
        ),
        SettingsSearchItem(
            SettingsSectionId.Advanced,
            stringResource(R.string.singbox_override_script_title),
            stringResource(R.string.singbox_override_script_summary),
        ),
        SettingsSearchItem(
            SettingsSectionId.Advanced,
            stringResource(R.string.settings_run_mode),
        ),
        SettingsSearchItem(SettingsSectionId.Proxy, stringResource(R.string.settings_local_proxy), localProxySummary),
        SettingsSearchItem(
            SettingsSectionId.Vpn,
            stringResource(R.string.settings_start_on_boot),
            stringResource(R.string.settings_auto_connect_summary),
        ),
        SettingsSearchItem(
            SettingsSectionId.Proxy,
            stringResource(R.string.settings_traffic_stats_notification),
            stringResource(R.string.settings_traffic_stats_notification_summary),
        ),
        SettingsSearchItem(
            SettingsSectionId.Vpn,
            stringResource(R.string.settings_vpn_bypass_private_addresses),
            stringResource(R.string.settings_vpn_bypass_private_addresses_summary),
        ),
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            SettingsSearchItem(
                SettingsSectionId.Vpn,
                stringResource(R.string.settings_vpn_append_http_proxy),
                stringResource(R.string.settings_vpn_append_http_proxy_summary),
            )
        } else {
            null
        },
        SettingsSearchItem(
            SettingsSectionId.Vpn,
            stringResource(R.string.settings_vpn_hev_tun),
            stringResource(R.string.settings_vpn_hev_tun_summary),
        ),
        SettingsSearchItem(SettingsSectionId.Tun, stringResource(R.string.settings_tun), tunSummary),
        SettingsSearchItem(
            SettingsSectionId.Tproxy,
            stringResource(R.string.settings_start_on_boot),
            stringResource(R.string.settings_root_boot_script_summary),
        ),
        SettingsSearchItem(
            SettingsSectionId.Tproxy,
            stringResource(R.string.settings_service_control),
            stringResource(R.string.settings_service_control_summary),
        ),
        if (runMode.supportsRootDeepSleep()) SettingsSearchItem(
            SettingsSectionId.Tproxy,
            stringResource(R.string.settings_root_deep_sleep),
            stringResource(R.string.settings_root_deep_sleep_summary),
        ) else null,
        SettingsSearchItem(
            SettingsSectionId.Tproxy,
            stringResource(R.string.settings_root_fake_icmp),
            stringResource(R.string.settings_root_fake_icmp_summary),
        ),
        if (runMode.supportsRootEbpfMatcher()) SettingsSearchItem(
            SettingsSectionId.Tproxy,
            stringResource(R.string.settings_root_ebpf_matcher),
            stringResource(R.string.settings_root_ebpf_matcher_summary),
        ) else null,
        if (enableRootEbpfRules || runMode == RunModeBpf2Socks || useTunSharedNetwork) SettingsSearchItem(
            SettingsSectionId.Tproxy,
            stringResource(R.string.settings_root_ebpf_bypass_direct_cidrs),
            if (useTunSharedNetwork) {
                tunBypassRuleSetsSummary
            } else {
                stringResource(R.string.settings_root_ebpf_bypass_direct_cidrs_summary)
            },
        ) else null,
        if (showEbpfOptions) SettingsSearchItem(
            SettingsSectionId.Tproxy,
            stringResource(R.string.settings_root_ebpf_bypass_private_addresses),
            stringResource(R.string.settings_root_ebpf_bypass_private_addresses_summary),
        ) else null,
        if (!enableIpv6) SettingsSearchItem(
            SettingsSectionId.Tproxy,
            stringResource(R.string.settings_root_ipv6_disabler),
            stringResource(R.string.settings_root_ipv6_disabler_summary),
        ) else null,
        SettingsSearchItem(
            SettingsSectionId.Tproxy,
            stringResource(
                if (useTunSharedNetwork) {
                    R.string.settings_tun_shared_network
                } else {
                    R.string.settings_external_interfaces
                },
            ),
            externalInterfacesSummary,
        ),
        if (useTunSharedNetwork) {
            null
        } else {
            SettingsSearchItem(
                SettingsSectionId.Tproxy,
                stringResource(R.string.settings_ignored_interfaces),
                ignoredInterfacesSummary,
            )
        },
        if (useTunSharedNetwork) {
            null
        } else {
            SettingsSearchItem(
                SettingsSectionId.Tproxy,
                stringResource(R.string.settings_private_addresses),
                privateAddressesSummary,
            )
        },
        if (showEbpfOptions) SettingsSearchItem(
            SettingsSectionId.Tproxy,
            stringResource(R.string.settings_ebpf_data_plane),
            summary = stringResource(R.string.settings_ebpf_local_data_plane_summary),
        ) else null,
        if (showEbpfOptions) SettingsSearchItem(
            SettingsSectionId.Tproxy,
            stringResource(R.string.settings_ebpf_dns_mode),
            summary = stringResource(
                if (enableLocalDns) R.string.settings_ebpf_local_dns_mode_summary
                else R.string.settings_ebpf_dns_disabled,
            ),
        ) else null,
        SettingsSearchItem(
            SettingsSectionId.Apps,
            stringResource(R.string.settings_config_preview),
            stringResource(R.string.settings_config_preview_summary),
        ),
        SettingsSearchItem(SettingsSectionId.Apps, stringResource(R.string.core_logs_title)),
        SettingsSearchItem(SettingsSectionId.Apps, stringResource(R.string.settings_logcat)),
        SettingsSearchItem(
            SettingsSectionId.Apps,
            stringResource(R.string.settings_backup_user_data),
            stringResource(R.string.settings_backup_user_data_summary),
        ),
        SettingsSearchItem(
            SettingsSectionId.Apps,
            stringResource(R.string.settings_restore_user_data),
            stringResource(R.string.settings_restore_user_data_summary),
        ),
        SettingsSearchItem(SettingsSectionId.Apps, stringResource(R.string.settings_about_project)),
        SettingsSearchItem(SettingsSectionId.Apps, stringResource(R.string.settings_open_source_licenses)),
    ).filter { item ->
        when (item.section) {
            SettingsSectionId.Vpn -> runMode == RunModeVpnService
            SettingsSectionId.Tproxy -> runMode.isRootRunMode()
            SettingsSectionId.Tun -> runMode.showsTunSettings()
            else -> true
        }
    }
}

@Composable
internal fun SettingsNestedSearchResults(
    query: String,
    entries: List<SettingsSearchEntry>,
) {
    val results = filterSettingsSearchEntries(entries, query)
    if (results.isEmpty()) return
    SmallTitle(text = stringResource(R.string.settings_search_results))
    SettingsSectionCard {
        results.forEach { entry ->
            SettingsActionRow(
                title = entry.title,
                summary = entry.parent,
                icon = entry.icon,
                accent = entry.accent,
                onClick = entry.onClick,
            )
        }
    }
}

@Composable
internal fun settingsNestedSearchEntries(
    runMode: Int,
    onOpenDns: () -> Unit,
    onOpenSniffer: () -> Unit,
    onOpenLocalProxy: () -> Unit,
    onOpenTun: () -> Unit,
    onOpenExternalInterfaces: () -> Unit,
): List<SettingsSearchEntry> {
    val showEbpfOptions = runMode == RunModeEbpf
    val useTunSharedNetwork = showEbpfOptions || runMode == RunModeTun
    val dns = stringResource(R.string.settings_dns)
    val sniffer = stringResource(R.string.settings_sniffer)
    val localProxy = stringResource(R.string.settings_local_proxy)
    val tun = stringResource(R.string.settings_tun)
    val externalInterfaces = stringResource(
        if (useTunSharedNetwork) {
            R.string.settings_tun_shared_network
        } else {
            R.string.settings_external_interfaces
        },
    )

    val dnsItems = listOf(
        stringResource(R.string.settings_vpn_local_dns),
        stringResource(R.string.settings_dns_final),
        stringResource(R.string.settings_dns_default_domain_resolver),
        stringResource(R.string.settings_dns_cache_capacity),
        stringResource(R.string.settings_dns_optimistic_cache),
        stringResource(R.string.settings_dns_disable_cache),
        stringResource(R.string.settings_dns_disable_expire),
        stringResource(R.string.settings_dns_timeout),
        stringResource(R.string.settings_dns_section_servers),
    )
    val snifferItems = listOf(
        stringResource(R.string.settings_sniffer_enable),
        stringResource(R.string.settings_sniffer_protocols),
        stringResource(R.string.settings_sniffer_timeout),
    )
    val localProxyItems = listOfNotNull(
        if (runMode.usesRootSocksBridge()) stringResource(R.string.settings_root_socks5_port) else null,
        if (runMode == RunModeBpf2Socks) stringResource(R.string.settings_bpf2socks_bridge_port) else null,
        stringResource(R.string.settings_local_proxy_port),
        stringResource(R.string.settings_local_proxy_dynamic_port),
        stringResource(R.string.settings_local_proxy_listen_all_interfaces),
        stringResource(R.string.settings_local_proxy_username),
        stringResource(R.string.settings_local_proxy_password),
    )
    val tunItems = listOf(
        stringResource(R.string.settings_tun_mtu),
        stringResource(R.string.settings_tun_vpn_dns),
        stringResource(R.string.settings_tun_ipv4_cidr),
        stringResource(R.string.settings_tun_ipv6_cidr),
    )
    val externalItems = if (useTunSharedNetwork) {
        listOf(
            stringResource(R.string.settings_tun_shared_network_input),
            stringResource(R.string.settings_tun_shared_network_description),
        )
    } else {
        listOf(
            stringResource(R.string.settings_external_interfaces_wifi),
            stringResource(R.string.settings_external_interfaces_usb),
            stringResource(R.string.settings_external_interfaces_bluetooth),
            stringResource(R.string.settings_external_interfaces_ethernet),
        )
    }

    val ebpfDataPlane = stringResource(R.string.settings_ebpf_data_plane)
    val ebpfDnsMode = stringResource(R.string.settings_ebpf_dns_mode)
    return buildList {
        if (showEbpfOptions) {
            add(SettingsSearchEntry(ebpfDataPlane, externalInterfaces, Icons.Rounded.AccountTree, IconAccent.MaskPurple, onOpenExternalInterfaces))
            add(SettingsSearchEntry(ebpfDnsMode, externalInterfaces, Icons.Rounded.Dns, IconAccent.MaskBlueVariant, onOpenExternalInterfaces))
        }
        dnsItems.forEach { add(SettingsSearchEntry(it, dns, Icons.Rounded.Dns, IconAccent.MaskBlueVariant, onOpenDns)) }
        snifferItems.forEach { add(SettingsSearchEntry(it, sniffer, Icons.Rounded.TravelExplore, IconAccent.MaskGreen, onOpenSniffer)) }
        localProxyItems.forEach { add(SettingsSearchEntry(it, localProxy, Icons.Rounded.Router, IconAccent.MaskBlue, onOpenLocalProxy)) }
        if (runMode.showsTunSettings()) {
            tunItems.forEach { add(SettingsSearchEntry(it, tun, Icons.Rounded.SettingsInputComponent, IconAccent.MaskBlueVariant, onOpenTun)) }
        }
        if (runMode.isRootRunMode()) {
            externalItems.forEach { add(SettingsSearchEntry(it, externalInterfaces, Icons.Rounded.Cable, IconAccent.MaskGrey, onOpenExternalInterfaces)) }
        }
    }
}
