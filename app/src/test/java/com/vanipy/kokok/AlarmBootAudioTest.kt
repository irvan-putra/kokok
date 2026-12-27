package com.vanipy.kokok

import android.content.Context
import android.net.Uri
import android.os.UserManager
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34])
class AlarmBootAudioTest {
 @Test fun exactBytesAreLockedReadableAndStaleChoiceOrCorruptionIsRejected() {
  val c=RuntimeEnvironment.getApplication() as Context
  val um=shadowOf(c.getSystemService(UserManager::class.java))
  um.setUserUnlocked(true)
  val uri=Uri.parse("content://synthetic/alarm/one")
  val bytes=byteArrayOf(1,3,5,7,9)
  shadowOf(c.contentResolver).registerInputStream(uri,java.io.ByteArrayInputStream(bytes))
  AlarmSound.save(c,uri)
  assertNull(AlarmBootAudio.lockedFile(c))
  um.setUserUnlocked(false)
  val cached=AlarmBootAudio.lockedFile(c)
  assertNotNull(cached)
  assertArrayEquals(bytes,cached!!.readBytes())
  cached.writeBytes(byteArrayOf(9,8,7))
  assertNull(AlarmBootAudio.lockedFile(c))
  um.setUserUnlocked(true)
  c.getSharedPreferences("alarm_sound",0).edit().putString("uri","content://synthetic/alarm/two").commit()
  AlarmBootMirror.sound(c)
  um.setUserUnlocked(false)
  assertNull(AlarmBootAudio.lockedFile(c))
 }
 @Test fun failedRefreshCannotLeavePreviousSoundPlayable() {
  val c=RuntimeEnvironment.getApplication() as Context
  val um=shadowOf(c.getSystemService(UserManager::class.java));um.setUserUnlocked(true)
  val one=Uri.parse("content://synthetic/alarm/good")
  shadowOf(c.contentResolver).registerInputStream(one,java.io.ByteArrayInputStream(byteArrayOf(2,4,6)))
  AlarmSound.save(c,one)
  val two=Uri.parse("content://synthetic/alarm/empty")
  shadowOf(c.contentResolver).registerInputStream(two,java.io.ByteArrayInputStream(byteArrayOf()))
  AlarmSound.save(c,two)
  assertEquals(two,AlarmSound.selected(c))
  um.setUserUnlocked(false)
  assertNull(AlarmBootAudio.lockedFile(c))
 }
 @Test fun theLockedPlayerReadsTheCachedToneFromDisk() {
  val c=RuntimeEnvironment.getApplication() as Context
  val um=shadowOf(c.getSystemService(UserManager::class.java));um.setUserUnlocked(true)
  val uri=Uri.parse("content://synthetic/alarm/locked")
  shadowOf(c.contentResolver).registerInputStream(uri,java.io.ByteArrayInputStream(byteArrayOf(7,8,9)))
  AlarmSound.save(c,uri)
  um.setUserUnlocked(false)
  assertNotNull(AlarmBootAudio.lockedFile(c))
  org.robolectric.shadows.ShadowMediaPlayer.addMediaInfo(
   org.robolectric.shadows.util.DataSource.toDataSource(AlarmBootAudio.lockedFile(c)!!.absolutePath),
   org.robolectric.shadows.ShadowMediaPlayer.MediaInfo(1000, 0))
  val player=android.media.MediaPlayer()
  AlarmBootAudio.setDataSource(c,player)
  assertNotNull("the locked player plays the cached copy, not a provider", shadowOf(player).dataSource)
  // Set, then actually played: a source that cannot start is the same failure as no source.
  player.prepare()
  player.start()
  assertTrue("the locked tone has to be playing, not just selected", player.isPlaying)
  player.release()
 }

 @Test fun aCacheThatCannotBeFinishedLeavesNothingPlayable() {
  // The write starts, so the stream exists, and then the file cannot be moved into place: the
  // cleanup has to fail that stream rather than leave a half-written tone behind.
  val c=RuntimeEnvironment.getApplication() as Context
  val um=shadowOf(c.getSystemService(UserManager::class.java));um.setUserUnlocked(true)
  val uri=Uri.parse("content://synthetic/alarm/stuck")
  shadowOf(c.contentResolver).registerInputStream(uri,java.io.ByteArrayInputStream(byteArrayOf(4,4,4)))
  AlarmSound.save(c,uri)
  val target=java.io.File(c.createDeviceProtectedStorageContext().filesDir,"alarm-tone.bin")
  target.delete()
  target.mkdirs() // a directory where the tone file belongs: the rename cannot succeed
  java.io.File(target, "occupied").writeBytes(byteArrayOf(1)) // and it cannot be deleted either
  try {
   AlarmBootAudio.refresh(c)
   um.setUserUnlocked(false)
   assertNull("a tone that could not be finished is not playable", AlarmBootAudio.lockedFile(c))
  } finally {
   target.deleteRecursively()
   um.setUserUnlocked(true)
  }
 }

 @Test fun aCachedToneOutsideTheSizeLimitIsRefused() {
  val c=RuntimeEnvironment.getApplication() as Context
  val um=shadowOf(c.getSystemService(UserManager::class.java));um.setUserUnlocked(true)
  val uri=Uri.parse("content://synthetic/alarm/zero")
  shadowOf(c.contentResolver).registerInputStream(uri,java.io.ByteArrayInputStream(byteArrayOf(1,2,3)))
  AlarmSound.save(c,uri)
  AlarmBootMirror.sound(c)
  val target=java.io.File(c.createDeviceProtectedStorageContext().filesDir,"alarm-tone.bin")
  target.delete()
  target.createNewFile() // zero bytes: in the metadata, but not a tone
  val meta=c.createDeviceProtectedStorageContext().getSharedPreferences("alarm-tone-cache",0)
  meta.edit().putString("choice",AlarmSound.playbackUri(c).toString())
   .putString("sha256","e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855").commit()
  try {
   um.setUserUnlocked(false)
   assertNull("an empty cached file is not a tone", AlarmBootAudio.lockedFile(c))
  } finally {
   target.delete()
   um.setUserUnlocked(true)
  }
 }

 @Test fun aCachedToneThatCannotBeReadIsRefused() {
  val c=RuntimeEnvironment.getApplication() as Context
  val um=shadowOf(c.getSystemService(UserManager::class.java));um.setUserUnlocked(true)
  val uri=Uri.parse("content://synthetic/alarm/dir")
  shadowOf(c.contentResolver).registerInputStream(uri,java.io.ByteArrayInputStream(byteArrayOf(5,6,7)))
  AlarmSound.save(c,uri)
  AlarmBootMirror.sound(c)
  val target=java.io.File(c.createDeviceProtectedStorageContext().filesDir,"alarm-tone.bin")
  target.delete()
  target.mkdirs() // a directory has a length in range and cannot be read as bytes
  val meta=c.createDeviceProtectedStorageContext().getSharedPreferences("alarm-tone-cache",0)
  meta.edit().putString("choice",AlarmSound.playbackUri(c).toString())
   .putString("sha256","whatever").commit()
  try {
   um.setUserUnlocked(false)
   assertNull("a file that cannot be read is not a tone", AlarmBootAudio.lockedFile(c))
  } finally {
   target.deleteRecursively()
   um.setUserUnlocked(true)
  }
 }

 @Test fun theLockedPlayerRefusesWhenNothingWasCached() {
  val c=RuntimeEnvironment.getApplication() as Context
  val um=shadowOf(c.getSystemService(UserManager::class.java));um.setUserUnlocked(true)
  val uri=Uri.parse("content://synthetic/alarm/missing")
  AlarmSound.save(c,uri)
  java.io.File(c.createDeviceProtectedStorageContext().filesDir,"alarm-tone.bin").delete()
  c.createDeviceProtectedStorageContext().getSharedPreferences("alarm-tone-cache",0).edit().clear().commit()
  um.setUserUnlocked(false)
  try {
   val player=android.media.MediaPlayer()
   try {
    AlarmBootAudio.setDataSource(c,player)
    fail("a locked player with no cached tone must refuse rather than play the provider")
   } catch (expected: IllegalStateException) {
    assertTrue("and it says the tone is unavailable, got: " + expected.message,
     expected.message.orEmpty().contains("unavailable"))
   } finally {
    player.release()
    um.setUserUnlocked(true)
   }
  } finally {
   um.setUserUnlocked(true)
  }
 }

 @Test fun aCachedToneLargerThanTheLimitIsRefused() {
  // The limit is 32 MiB. A sparse file is that long without taking the space, so the upper bound
  // of the length check is reached for real rather than reasoned about.
  val c=RuntimeEnvironment.getApplication() as Context
  val um=shadowOf(c.getSystemService(UserManager::class.java));um.setUserUnlocked(true)
  val uri=Uri.parse("content://synthetic/alarm/huge")
  shadowOf(c.contentResolver).registerInputStream(uri,java.io.ByteArrayInputStream(byteArrayOf(1)))
  AlarmSound.save(c,uri)
  AlarmBootMirror.sound(c)
  val target=java.io.File(c.createDeviceProtectedStorageContext().filesDir,"alarm-tone.bin")
  target.delete()
  java.io.RandomAccessFile(target,"rw").use { it.setLength(33L * 1024 * 1024) }
  val meta=c.createDeviceProtectedStorageContext().getSharedPreferences("alarm-tone-cache",0)
  meta.edit().putString("choice",AlarmSound.playbackUri(c).toString())
   .putString("sha256","whatever").commit()
  try {
   um.setUserUnlocked(false)
   assertNull("a tone past the size limit is not playable", AlarmBootAudio.lockedFile(c))
  } finally {
   target.delete()
   um.setUserUnlocked(true)
  }
 }

 @Test fun aWriteThatFailsHalfwayLeavesNoPlayableTone() {
  // The stream exists and the write into it fails, which is the only path where the cleanup has a
  // stream to fail. The atomic file is a seam for exactly this, as it is in SleepStore.
  val c=RuntimeEnvironment.getApplication() as Context
  val um=shadowOf(c.getSystemService(UserManager::class.java));um.setUserUnlocked(true)
  val uri=Uri.parse("content://synthetic/alarm/failing")
  shadowOf(c.contentResolver).registerInputStream(uri,java.io.ByteArrayInputStream(byteArrayOf(1,2,3,4)))
  AlarmSound.save(c,uri)
  val original=AlarmBootAudio.atomicFor
  AlarmBootAudio.atomicFor = { base ->
   object : android.util.AtomicFile(base) {
    override fun startWrite(): java.io.FileOutputStream {
     val real = super.startWrite()
     return object : java.io.FileOutputStream(real.fd) {
      override fun write(b: ByteArray) { throw java.io.IOException("the disk is full") }
     }
    }
   }
  }
  // A second, unread stream for the same uri: the first pass above consumed the registered one,
  // and a refresh that cannot even open the tone never reaches the write this test is about.
  shadowOf(c.contentResolver).registerInputStream(uri,java.io.ByteArrayInputStream(byteArrayOf(1,2,3,4)))
  try {
   AlarmBootAudio.refresh(c)
  } finally {
   AlarmBootAudio.atomicFor = original
  }
  um.setUserUnlocked(false)
  assertNull("a write that failed leaves nothing playable", AlarmBootAudio.lockedFile(c))
  um.setUserUnlocked(true)
 }
}
