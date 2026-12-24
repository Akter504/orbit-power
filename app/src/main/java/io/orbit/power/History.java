package io.orbit.power;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.os.Handler;
import android.os.Looper;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** One rolling series per profile and Bluetooth address, only on the phone. */
final class History extends SQLiteOpenHelper {
  static final int LIMIT = 1440;

  static final class Row {
    final long t;
    final double[] v;

    Row(long t, double soc, double input, double output) {
      this.t = t;
      v = new double[] {soc, input, output};
    }
  }

  interface Result {
    void rows(List<Row> rows);
  }

  private final ExecutorService queue = Executors.newSingleThreadExecutor();
  private final Handler main = new Handler(Looper.getMainLooper());
  private final Runnable error;
  private volatile boolean closed = false;

  History(Context c, Runnable error) {
    super(c.getApplicationContext(), "orbit.db", null, 1);
    this.error = error;
  }

  @Override
  public void onCreate(SQLiteDatabase db) {
    db.execSQL(
        "CREATE TABLE samples (device TEXT NOT NULL, stamp INTEGER NOT NULL, soc REAL, incoming"
            + " REAL, outgoing REAL, PRIMARY KEY (device,stamp))");
  }

  @Override
  public void onUpgrade(SQLiteDatabase db, int before, int after) {
    throw new IllegalStateException("Missing database migration");
  }

  private void run(Runnable task) {
    if (!closed)
      queue.execute(
          () -> {
            try {
              task.run();
            } catch (RuntimeException problem) {
              main.post(
                  () -> {
                    if (!closed) error.run();
                  });
            }
          });
  }

  void save(String device, Row r) {
    run(
        () -> {
          SQLiteDatabase db = getWritableDatabase();
          ContentValues v = new ContentValues();
          v.put("device", device);
          v.put("stamp", r.t);
          String[] fields = {"soc", "incoming", "outgoing"};
          for (int i = 0; i < 3; i++) if (!Double.isNaN(r.v[i])) v.put(fields[i], r.v[i]);
          db.beginTransaction();
          try {
            db.insertWithOnConflict("samples", null, v, SQLiteDatabase.CONFLICT_REPLACE);
            db.execSQL(
                "DELETE FROM samples WHERE device=? AND stamp < (SELECT stamp FROM samples WHERE"
                    + " device=? ORDER BY stamp DESC LIMIT 1 OFFSET "
                    + (LIMIT - 1)
                    + ")",
                new Object[] {device, device});
            db.setTransactionSuccessful();
          } finally {
            db.endTransaction();
          }
        });
  }

  private static double val(Cursor c, int i) {
    return c.isNull(i) ? Double.NaN : c.getDouble(i);
  }

  void load(String device, Result callback) {
    run(
        () -> {
          ArrayList<Row> list = new ArrayList<>();
          try (Cursor c =
              getReadableDatabase()
                  .rawQuery(
                      "SELECT stamp,soc,incoming,outgoing FROM samples WHERE device=? ORDER BY"
                          + " stamp",
                      new String[] {device})) {
            while (c.moveToNext()) list.add(new Row(c.getLong(0), val(c, 1), val(c, 2), val(c, 3)));
          }
          main.post(
              () -> {
                if (!closed) callback.rows(list);
              });
        });
  }

  void clear(String id) {
    run(() -> getWritableDatabase().delete("samples", "device=?", new String[] {id}));
  }

  void finish() {
    closed = true;
    queue.execute(this::close);
    queue.shutdown();
  }
}
