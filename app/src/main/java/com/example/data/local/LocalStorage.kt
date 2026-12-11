package com.example.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import androidx.room.*
import kotlinx.coroutines.flow.*

enum class OperationCategory(val labelZh: String) { SYSTEM_SETTING("系统微调"), BACKGROUND_ACTIVITY("后台管控"), BLOATWARE_AD("预装与广告"), CARRIER_TELEMETRY("运营商遥测"), SHAKE_AD("摇一摇广告"), CLIPBOARD_PERM("剪贴板权限"), NETWORK_PERM("联网权限"), SMART_MANAGER("智能管理器") }
enum class ExecutionMode(val labelZh: String) { SHIZUKU("Shizuku 免Root直执"), SYSTEM_WRITE("系统设置直写"), GUIDED_STAGE("可逆方案/ADB同步") }
enum class OperationStatus(val labelZh: String) { APPLIED("已生效 · 可还原"), UNDONE("已还原") }

@Entity(tableName = "operation_snapshots")
data class OperationSnapshotEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L, val operationKey: String, val category: OperationCategory, val title: String,
    val targetIdentifier: String, val previousValue: String, val appliedValue: String, val applyCommand: String, val undoCommand: String,
    val executionMode: ExecutionMode, val status: OperationStatus, val createdAtMillis: Long = System.currentTimeMillis(), val updatedAtMillis: Long = System.currentTimeMillis()
)

class TunerTypeConverters {
    @TypeConverter fun fromCategory(v: OperationCategory) = v.name
    @TypeConverter fun toCategory(v: String) = OperationCategory.entries.firstOrNull { it.name == v } ?: OperationCategory.SYSTEM_SETTING
    @TypeConverter fun fromExecutionMode(v: ExecutionMode) = v.name
    @TypeConverter fun toExecutionMode(v: String) = ExecutionMode.entries.firstOrNull { it.name == v } ?: ExecutionMode.GUIDED_STAGE
    @TypeConverter fun fromStatus(v: OperationStatus) = v.name
    @TypeConverter fun toStatus(v: String) = OperationStatus.entries.firstOrNull { it.name == v } ?: OperationStatus.APPLIED
}

@Dao
interface OperationSnapshotDao {
    @Query("SELECT * FROM operation_snapshots ORDER BY updatedAtMillis DESC") fun observeAll(): Flow<List<OperationSnapshotEntity>>
    @Query("SELECT * FROM operation_snapshots WHERE status = 'APPLIED' ORDER BY updatedAtMillis DESC") fun observeApplied(): Flow<List<OperationSnapshotEntity>>
    @Query("SELECT * FROM operation_snapshots WHERE operationKey = :key AND status = 'APPLIED' ORDER BY updatedAtMillis DESC LIMIT 1") suspend fun getActiveByKey(key: String): OperationSnapshotEntity?
    @Query("SELECT * FROM operation_snapshots WHERE id = :id LIMIT 1") suspend fun getById(id: Long): OperationSnapshotEntity?
    @Query("SELECT * FROM operation_snapshots WHERE status = 'APPLIED' ORDER BY updatedAtMillis DESC") suspend fun getAllAppliedOnce(): List<OperationSnapshotEntity>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insert(entity: OperationSnapshotEntity): Long
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertAll(entities: List<OperationSnapshotEntity>)
    @Update suspend fun update(entity: OperationSnapshotEntity)
    @Update suspend fun updateAll(entities: List<OperationSnapshotEntity>)
    @Query("DELETE FROM operation_snapshots WHERE status = 'UNDONE'") suspend fun clearUndone()
}

@Database(entities = [OperationSnapshotEntity::class], version = 1, exportSchema = false)
@TypeConverters(TunerTypeConverters::class)
abstract class AppDatabase : RoomDatabase() {
    abstract fun operationSnapshotDao(): OperationSnapshotDao
    companion object {
        @Volatile private var INSTANCE: AppDatabase? = null
        fun getInstance(context: Context): AppDatabase = INSTANCE ?: synchronized(this) { INSTANCE ?: Room.databaseBuilder(context.applicationContext, AppDatabase::class.java, "starshield_tuner.db").build().also { INSTANCE = it } }
    }
}

private val Context.tunerDataStore: DataStore<Preferences> by preferencesDataStore(name = "tuner_prefs")
enum class ThemeModePreference(val labelZh: String) { SYSTEM("跟随系统"), DARK("深邃夜幕"), LIGHT("晴空极简") }
data class TunerPreferences(
    val onlyShowInstalled: Boolean = true,
    val themeMode: ThemeModePreference = ThemeModePreference.SYSTEM,
    val autoLockSettings: Boolean = true,
    val showDetails: Boolean = false
)

class TunerPreferencesRepository(private val context: Context) {
    private val keyInstalled = booleanPreferencesKey("only_show_installed")
    private val keyTheme = stringPreferencesKey("theme_mode")
    private val keyLock = booleanPreferencesKey("auto_lock_settings")
    private val keyDetails = booleanPreferencesKey("show_details")
    val preferences: Flow<TunerPreferences> = context.tunerDataStore.data.map { p ->
        TunerPreferences(
            onlyShowInstalled = p[keyInstalled] ?: true,
            themeMode = ThemeModePreference.entries.firstOrNull { it.name == p[keyTheme] } ?: ThemeModePreference.SYSTEM,
            autoLockSettings = p[keyLock] ?: true,
            showDetails = p[keyDetails] ?: false
        )
    }
    suspend fun setOnlyShowInstalled(value: Boolean) { context.tunerDataStore.edit { it[keyInstalled] = value } }
    suspend fun setThemeMode(mode: ThemeModePreference) { context.tunerDataStore.edit { it[keyTheme] = mode.name } }
    suspend fun setAutoLockSettings(enabled: Boolean) { context.tunerDataStore.edit { it[keyLock] = enabled } }
    suspend fun setShowDetails(enabled: Boolean) { context.tunerDataStore.edit { it[keyDetails] = enabled } }
}
