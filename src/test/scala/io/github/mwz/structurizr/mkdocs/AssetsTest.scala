/*
 * Copyright 2024-2026 Michael Wizner and contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package io.github.mwz.structurizr.mkdocs

import cats.effect.IO
import cats.effect.kernel.Resource
import cats.syntax.apply.*
import fs2.io.file.Files
import fs2.io.file.Path
import munit.CatsEffectSuite

import java.io.IOException
import java.nio.file.Files as NioFiles

class AssetsTest extends CatsEffectSuite:
  val tmpSourceDir = ResourceTestLocalFixture("tmpSourceDir", Files[IO].tempDirectory)
  val tmpTargetDir = ResourceTestLocalFixture("tmpTargetDir", Files[IO].tempDirectory)

  def tmpFile(dir: Path, content: String): Resource[IO, Path] =
    Files[IO].createDirectories(dir).toResource *>
      Files[IO]
        .tempFile(Some(dir), "", ".tmp", None)
        .evalMap(path => IO(NioFiles.writeString(path.toNioPath, content)).as(path))

  override def munitFixtures = List(tmpSourceDir, tmpTargetDir)

  test("succeed if nothing to copy"):
    val source = tmpSourceDir()
    val target = tmpTargetDir()

    val copy = Assets(AssetsPathConfig(source.toNioPath, target.toNioPath)).copy()

    assertIO(
      copy *> IO.both(Files[IO].walk(source).compile.toList, Files[IO].walk(target).compile.toList),
      (List(source), List(target))
    )

  test("succeed if assets source directory does not exist"):
    val source = tmpSourceDir()
    val target = tmpTargetDir()
    val copy = Assets(AssetsPathConfig((source / "does-not-exist").toNioPath, target.toNioPath)).copy()

    assertIO(
      copy *> Files[IO].walk(target).compile.toList,
      List(target)
    )

  test("write decoded ADR images even without a static assets directory"):
    val target: Path = tmpTargetDir()
    val conf = AssetsPathConfig((tmpSourceDir() / "missing").toNioPath, target.toNioPath)
    val image = Adrs.Attachment("adrs/collection/figures/display.png", "AQID")
    val other = Adrs.Attachment("adrs/locker/figures/display.png", "BAUG")
    Assets(conf, List(image, other)).copy() *>
      assertIO(Files[IO].readAll(target / image.path).compile.toList, List[Byte](1, 2, 3)) *>
      assertIO(Files[IO].readAll(target / other.path).compile.toList, List[Byte](4, 5, 6))

  test("refuse escaping image names and preserve conflicting static assets"):
    val source: Path = tmpSourceDir()
    val target: Path = tmpTargetDir()
    val conf = AssetsPathConfig(source.toNioPath, target.toNioPath)
    val invalid = Adrs.Attachment("adrs/locker/../../unrelated.png", "AQID")
    val image = Adrs.Attachment("adrs/locker/display.png", "AQID")
    interceptIO[IOException](Assets(conf, List(invalid)).copy()) *>
      Files[IO].createDirectories(source / "adrs/locker") *>
      fs2.Stream.emit("original").through(Files[IO].writeUtf8(source / image.path)).compile.drain *>
      interceptIO[IOException](Assets(conf, List(image)).copy()) *>
      assertIO(Files[IO].readUtf8(target / image.path).compile.string, "original")

  test("do not follow symbolic links when exporting ADR images"):
    val source: Path = tmpSourceDir()
    val target: Path = tmpTargetDir()
    val conf = AssetsPathConfig(source.toNioPath, target.toNioPath)
    val image = Adrs.Attachment("adrs/locker/display.png", "AQID")
    Files[IO].createDirectories(target / "adrs") *>
      Files[IO].createSymbolicLink(target / "adrs/locker", source) *>
      interceptIO[IOException](Assets(conf, List(image)).copy()) *>
      assertIO(Files[IO].exists(source / "display.png"), false)

  test("copy files recursively and overwrite files"):
    val source = tmpSourceDir()
    val target = tmpTargetDir()

    tmpFile(source, "hello")
      .both(tmpFile(source / "subdir", "world"))
      .use { case (file1, file2) =>
        // copy files, overwrite file2 and copy again
        Assets(AssetsPathConfig(source.toNioPath, target.toNioPath)).copy() *>
          IO(NioFiles.writeString(file2.toNioPath, "asdf")) *>
          Assets(AssetsPathConfig(source.toNioPath, target.toNioPath)).copy() *>
          IO.both(Files[IO].walk(source).compile.toList, Files[IO].walk(target).compile.toList)
            .map { (sourceFiles, destFiles) =>
              // check if the same files present in source and destination dirs
              assertEquals(sourceFiles.map(source.relativize).toSet, destFiles.map(target.relativize).toSet)
            }
            .flatMap { _ =>
              val content =
                Files[IO].readUtf8(target.resolve(source.relativize(file1))) ++
                  Files[IO].readUtf8(target.resolve(source.relativize(file2)))
              // check if the content of the copied files are as expected
              assertIO(content.compile.toList, List("hello", "asdf"))
            }
      }
      .unsafeRunSync()
