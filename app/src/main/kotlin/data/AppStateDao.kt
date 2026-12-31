// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import app.AppState

@Dao
internal abstract class AppStateDao {
    @Transaction
    open suspend fun loadState(): PersistedAppState {
        return PersistedAppState(
            metadata = findMetadata(),
            outboundGroups = findOutboundGroups(),
            outbounds = findOutbounds(),
            endpoints = findEndpoints(),
            selectors = findSelectors(),
            routeRules = findRouteRules(),
            dnsServers = findDnsServers(),
            dnsRules = findDnsRules(),
            customResourceFiles = findCustomResourceFiles(),
            proxyAppListSelectedApps = findProxyAppListSelectedApps(),
        )
    }

    @Transaction
    open suspend fun saveState(previousState: AppState, nextState: AppState, replaceAll: Boolean) {
        val metadata = AppStateMetadataEntity.from(nextState)
        if (replaceAll || AppStateMetadataEntity.from(previousState) != metadata) {
            insertMetadata(metadata)
        }

        if (replaceAll || previousState.outboundGroups != nextState.outboundGroups) {
            saveList(
                replaceAll = replaceAll,
                keyOf = OutboundGroupEntity::id,
                find = ::findOutboundGroups,
                deleteAll = ::deleteOutboundGroups,
                delete = ::deleteOutboundGroupsById,
                insert = ::insertOutboundGroups,
                update = ::updateOutboundGroups,
            ) { current ->
                entitiesWithStablePositions(
                    current = current,
                    next = nextState.outboundGroups,
                    currentKeyOf = OutboundGroupEntity::id,
                    currentPositionOf = OutboundGroupEntity::position,
                    nextKeyOf = { it.id },
                    entityOf = OutboundGroupEntity::from,
                )
            }
        }

        if (replaceAll || previousState.outbounds != nextState.outbounds) {
            saveList(
                replaceAll = replaceAll,
                keyOf = OutboundEntity::id,
                find = ::findOutbounds,
                deleteAll = ::deleteOutbounds,
                delete = ::deleteOutboundsById,
                insert = ::insertOutbounds,
                update = ::updateOutbounds,
            ) { current ->
                if (current == null) return@saveList outboundEntitiesForReplacement(nextState.outbounds)
                val positionById = buildMap {
                    nextState.outbounds.groupBy { it.groupId }.forEach { [groupId, outbounds] ->
                        putAll(
                            stablePositions(
                                current.filter { it.groupId == groupId }
                                    .map { PositionedKey(it.id, it.position) },
                                outbounds.map { it.id },
                            ),
                        )
                    }
                }
                nextState.outbounds.map { outbound ->
                    OutboundEntity.from(positionById.getValue(outbound.id), outbound)
                }
            }
        }

        if (replaceAll || previousState.endpoints != nextState.endpoints) {
            saveList(
                replaceAll = replaceAll,
                keyOf = EndpointEntity::id,
                find = ::findEndpoints,
                deleteAll = ::deleteEndpoints,
                delete = ::deleteEndpointsById,
                insert = ::insertEndpoints,
                update = ::updateEndpoints,
            ) { current ->
                entitiesWithStablePositions(
                    current = current,
                    next = nextState.endpoints,
                    currentKeyOf = EndpointEntity::id,
                    currentPositionOf = EndpointEntity::position,
                    nextKeyOf = { it.id },
                    entityOf = EndpointEntity::from,
                )
            }
        }

        if (replaceAll || previousState.selectors != nextState.selectors) {
            saveList(
                replaceAll = replaceAll,
                keyOf = SelectorEntity::id,
                find = ::findSelectors,
                deleteAll = ::deleteSelectors,
                delete = ::deleteSelectorsById,
                insert = ::insertSelectors,
                update = ::updateSelectors,
            ) { current ->
                entitiesWithStablePositions(
                    current = current,
                    next = nextState.selectors,
                    currentKeyOf = SelectorEntity::id,
                    currentPositionOf = SelectorEntity::position,
                    nextKeyOf = { it.id },
                    entityOf = SelectorEntity::from,
                )
            }
        }

        if (replaceAll || previousState.routeRules != nextState.routeRules) {
            saveList(
                replaceAll = replaceAll,
                keyOf = RouteRuleEntity::id,
                find = ::findRouteRules,
                deleteAll = ::deleteRouteRules,
                delete = ::deleteRouteRulesById,
                insert = ::insertRouteRules,
                update = ::updateRouteRules,
            ) { current ->
                entitiesWithStablePositions(
                    current = current,
                    next = nextState.routeRules,
                    currentKeyOf = RouteRuleEntity::id,
                    currentPositionOf = RouteRuleEntity::position,
                    nextKeyOf = { it.id },
                    entityOf = RouteRuleEntity::from,
                )
            }
        }

        if (replaceAll || previousState.dnsServers != nextState.dnsServers) {
            saveList(
                replaceAll = replaceAll,
                keyOf = DnsServerEntity::id,
                find = ::findDnsServers,
                deleteAll = ::deleteDnsServers,
                delete = ::deleteDnsServersById,
                insert = ::insertDnsServers,
                update = ::updateDnsServers,
            ) { current ->
                entitiesWithStablePositions(
                    current = current,
                    next = nextState.dnsServers,
                    currentKeyOf = DnsServerEntity::id,
                    currentPositionOf = DnsServerEntity::position,
                    nextKeyOf = { it.id },
                    entityOf = DnsServerEntity::from,
                )
            }
        }

        if (replaceAll || previousState.dnsRules != nextState.dnsRules) {
            saveList(
                replaceAll = replaceAll,
                keyOf = DnsRuleEntity::id,
                find = ::findDnsRules,
                deleteAll = ::deleteDnsRules,
                delete = ::deleteDnsRulesById,
                insert = ::insertDnsRules,
                update = ::updateDnsRules,
            ) { current ->
                entitiesWithStablePositions(
                    current = current,
                    next = nextState.dnsRules,
                    currentKeyOf = DnsRuleEntity::id,
                    currentPositionOf = DnsRuleEntity::position,
                    nextKeyOf = { it.id },
                    entityOf = DnsRuleEntity::from,
                )
            }
        }

        if (replaceAll || previousState.customResourceFiles != nextState.customResourceFiles) {
            saveList(
                replaceAll = replaceAll,
                keyOf = CustomResourceFileEntity::id,
                find = ::findCustomResourceFiles,
                deleteAll = ::deleteCustomResourceFiles,
                delete = ::deleteCustomResourceFilesById,
                insert = ::insertCustomResourceFiles,
                update = ::updateCustomResourceFiles,
            ) { current ->
                entitiesWithStablePositions(
                    current = current,
                    next = nextState.customResourceFiles,
                    currentKeyOf = CustomResourceFileEntity::id,
                    currentPositionOf = CustomResourceFileEntity::position,
                    nextKeyOf = { it.id },
                    entityOf = CustomResourceFileEntity::from,
                )
            }
        }

        if (replaceAll || previousState.proxyAppListSelectedApps != nextState.proxyAppListSelectedApps) {
            saveList(
                replaceAll = replaceAll,
                keyOf = ProxyAppListSelectedAppEntity::packageKey,
                find = ::findProxyAppListSelectedApps,
                deleteAll = ::deleteProxyAppListSelectedApps,
                delete = ::deleteProxyAppListSelectedAppsByPackageKey,
                insert = ::insertProxyAppListSelectedApps,
                update = ::updateProxyAppListSelectedApps,
            ) { current ->
                entitiesWithStablePositions(
                    current = current,
                    next = nextState.proxyAppListSelectedApps,
                    currentKeyOf = ProxyAppListSelectedAppEntity::packageKey,
                    currentPositionOf = ProxyAppListSelectedAppEntity::position,
                    nextKeyOf = { it },
                    entityOf = { position, packageKey ->
                        ProxyAppListSelectedAppEntity(position = position, packageKey = packageKey)
                    },
                )
            }
        }
    }

    // A full replacement uses sequential positions and does not read the previous rows.
    private suspend fun <E, K> saveList(
        replaceAll: Boolean,
        keyOf: (E) -> K,
        find: suspend () -> List<E>,
        deleteAll: suspend () -> Unit,
        delete: suspend (Set<K>) -> Unit,
        insert: suspend (List<E>) -> Unit,
        update: suspend (List<E>) -> Unit,
        entities: (current: List<E>?) -> List<E>,
    ) {
        if (replaceAll) {
            val replacement = entities(null)
            deleteAll()
            if (replacement.isNotEmpty()) insert(replacement)
            return
        }
        val current = find()
        val delta = entityDelta(current, entities(current), keyOf)
        if (delta.removedKeys.isNotEmpty()) delete(delta.removedKeys)
        if (delta.added.isNotEmpty()) insert(delta.added)
        if (delta.updated.isNotEmpty()) update(delta.updated)
    }

    private fun <S, E, K> entitiesWithStablePositions(
        current: List<E>?,
        next: List<S>,
        currentKeyOf: (E) -> K,
        currentPositionOf: (E) -> Int,
        nextKeyOf: (S) -> K,
        entityOf: (Int, S) -> E,
    ): List<E> {
        if (current == null) return next.mapIndexed(entityOf)
        val positions = stablePositions(
            current.map { PositionedKey(currentKeyOf(it), currentPositionOf(it)) },
            next.map(nextKeyOf),
        )
        return next.map { state -> entityOf(positions.getValue(nextKeyOf(state)), state) }
    }

    @Query("SELECT * FROM outbound_groups ORDER BY position ASC")
    protected abstract suspend fun findOutboundGroups(): List<OutboundGroupEntity>

    @Query("SELECT * FROM outbounds ORDER BY groupId ASC, position ASC, id ASC")
    protected abstract suspend fun findOutbounds(): List<OutboundEntity>

    @Query("SELECT * FROM endpoints ORDER BY position ASC")
    protected abstract suspend fun findEndpoints(): List<EndpointEntity>

    @Query("SELECT * FROM selectors ORDER BY position ASC")
    protected abstract suspend fun findSelectors(): List<SelectorEntity>

    @Query("SELECT * FROM app_state_metadata WHERE id = 1")
    protected abstract suspend fun findMetadata(): AppStateMetadataEntity?

    @Query("SELECT * FROM route_rules ORDER BY position ASC")
    protected abstract suspend fun findRouteRules(): List<RouteRuleEntity>

    @Query("SELECT * FROM dns_servers ORDER BY position ASC")
    protected abstract suspend fun findDnsServers(): List<DnsServerEntity>

    @Query("SELECT * FROM dns_rules ORDER BY position ASC")
    protected abstract suspend fun findDnsRules(): List<DnsRuleEntity>

    @Query("SELECT * FROM custom_resource_files ORDER BY position ASC")
    protected abstract suspend fun findCustomResourceFiles(): List<CustomResourceFileEntity>

    @Query("SELECT * FROM proxy_app_list_selected_apps ORDER BY position ASC")
    protected abstract suspend fun findProxyAppListSelectedApps(): List<ProxyAppListSelectedAppEntity>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    protected abstract suspend fun insertOutboundGroups(entities: List<OutboundGroupEntity>)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    protected abstract suspend fun insertOutbounds(entities: List<OutboundEntity>)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    protected abstract suspend fun insertEndpoints(entities: List<EndpointEntity>)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    protected abstract suspend fun insertSelectors(entities: List<SelectorEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    protected abstract suspend fun insertMetadata(entity: AppStateMetadataEntity)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    protected abstract suspend fun insertRouteRules(entities: List<RouteRuleEntity>)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    protected abstract suspend fun insertDnsServers(entities: List<DnsServerEntity>)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    protected abstract suspend fun insertDnsRules(entities: List<DnsRuleEntity>)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    protected abstract suspend fun insertCustomResourceFiles(entities: List<CustomResourceFileEntity>)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    protected abstract suspend fun insertProxyAppListSelectedApps(entities: List<ProxyAppListSelectedAppEntity>)

    @Update
    protected abstract suspend fun updateOutboundGroups(entities: List<OutboundGroupEntity>)

    @Update
    protected abstract suspend fun updateOutbounds(entities: List<OutboundEntity>)

    @Update
    protected abstract suspend fun updateEndpoints(entities: List<EndpointEntity>)

    @Update
    protected abstract suspend fun updateSelectors(entities: List<SelectorEntity>)

    @Update
    protected abstract suspend fun updateRouteRules(entities: List<RouteRuleEntity>)

    @Update
    protected abstract suspend fun updateDnsServers(entities: List<DnsServerEntity>)

    @Update
    protected abstract suspend fun updateDnsRules(entities: List<DnsRuleEntity>)

    @Update
    protected abstract suspend fun updateCustomResourceFiles(entities: List<CustomResourceFileEntity>)

    @Update
    protected abstract suspend fun updateProxyAppListSelectedApps(entities: List<ProxyAppListSelectedAppEntity>)

    @Query("DELETE FROM outbound_groups")
    protected abstract suspend fun deleteOutboundGroups()

    @Query("DELETE FROM outbounds")
    protected abstract suspend fun deleteOutbounds()

    @Query("DELETE FROM endpoints")
    protected abstract suspend fun deleteEndpoints()

    @Query("DELETE FROM selectors")
    protected abstract suspend fun deleteSelectors()

    @Query("DELETE FROM route_rules")
    protected abstract suspend fun deleteRouteRules()

    @Query("DELETE FROM dns_servers")
    protected abstract suspend fun deleteDnsServers()

    @Query("DELETE FROM dns_rules")
    protected abstract suspend fun deleteDnsRules()

    @Query("DELETE FROM custom_resource_files")
    protected abstract suspend fun deleteCustomResourceFiles()

    @Query("DELETE FROM proxy_app_list_selected_apps")
    protected abstract suspend fun deleteProxyAppListSelectedApps()

    @Query("DELETE FROM outbound_groups WHERE id IN (:ids)")
    protected abstract suspend fun deleteOutboundGroupsById(ids: Set<Int>)

    @Query("DELETE FROM outbounds WHERE id IN (:ids)")
    protected abstract suspend fun deleteOutboundsById(ids: Set<Int>)

    @Query("DELETE FROM endpoints WHERE id IN (:ids)")
    protected abstract suspend fun deleteEndpointsById(ids: Set<Int>)

    @Query("DELETE FROM selectors WHERE id IN (:ids)")
    protected abstract suspend fun deleteSelectorsById(ids: Set<Int>)

    @Query("DELETE FROM route_rules WHERE id IN (:ids)")
    protected abstract suspend fun deleteRouteRulesById(ids: Set<Int>)

    @Query("DELETE FROM dns_servers WHERE id IN (:ids)")
    protected abstract suspend fun deleteDnsServersById(ids: Set<Int>)

    @Query("DELETE FROM dns_rules WHERE id IN (:ids)")
    protected abstract suspend fun deleteDnsRulesById(ids: Set<Int>)

    @Query("DELETE FROM custom_resource_files WHERE id IN (:ids)")
    protected abstract suspend fun deleteCustomResourceFilesById(ids: Set<Int>)

    @Query("DELETE FROM proxy_app_list_selected_apps WHERE packageKey IN (:packageKeys)")
    protected abstract suspend fun deleteProxyAppListSelectedAppsByPackageKey(packageKeys: Set<String>)
}
