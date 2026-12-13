package pt.pauloliveira.wradio.data.local

import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.RoomDatabase
import pt.pauloliveira.wradio.data.local.dao.StationDao
import pt.pauloliveira.wradio.data.local.entity.StationEntity

@Database(
    entities = [StationEntity::class],
    version = 3,
    exportSchema = true,
    autoMigrations = [AutoMigration(from = 2, to = 3)]
)
abstract class WRadioDatabase : RoomDatabase() {

    abstract val stationDao: StationDao

}