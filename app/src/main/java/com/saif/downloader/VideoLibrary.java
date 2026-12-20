package com.saif.downloader;

import android.content.Context;
import androidx.room.*;

@Database(entities = VideoLibrary.Video.class, version = 1, exportSchema = false)
public abstract class VideoLibrary extends RoomDatabase {
    @Entity(tableName = "video")
    public static class Video {
        @PrimaryKey public long id;
        public long size;
        public long durationMs;
        public long positionMs;
        public String details;
        public String filename;
    }

    @Dao public interface Videos {
        @Query("SELECT * FROM video WHERE id=:id")
        Video read(long id);

        @Insert(onConflict = OnConflictStrategy.REPLACE)
        void save(Video row);

        @Query("UPDATE video SET positionMs=:position WHERE id=:id")
        void position(long id, long position);

        @Query("DELETE FROM video WHERE id=:id")
        void remove(long id);
    }

    public abstract Videos videos();
    private static VideoLibrary instance;
    public static synchronized Videos get(Context context) {
        if (instance == null) {
            instance = Room.databaseBuilder(context.getApplicationContext(), VideoLibrary.class, "velox-videos.db").build();
        }
        return instance.videos();
    }
}
