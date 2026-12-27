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
}
