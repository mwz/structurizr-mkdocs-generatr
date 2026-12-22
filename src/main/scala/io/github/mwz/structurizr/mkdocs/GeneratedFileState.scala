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
import cats.syntax.all.*
import fs2.Chunk
import fs2.Stream
import fs2.hashing.HashAlgorithm.SHA256
import fs2.hashing.Hashing
import fs2.io.file.CopyFlag.AtomicMove
import fs2.io.file.CopyFlag.ReplaceExisting
import fs2.io.file.CopyFlags
import fs2.io.file.Files
import fs2.io.file.Path as FS2Path
import io.circe.Json
import io.circe.JsonObject
import io.circe.parser.parse
import io.circe.syntax.*

import java.io.IOException
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.NoSuchFileException

private[mkdocs] object GeneratedFileState:
  private val sha256 = "[0-9a-f]{64}".r

  def read(path: FS2Path, kind: String): IO[Map[String, String]] =
    Files[IO]
      .readUtf8(path)
      .compile
      .string
      .flatMap { contents =>
        val decoded = for
          state <- parse(contents)
          cursor = state.hcursor
          version <- cursor.get[Int]("version")
          _       <- Either.cond(version == 1, (), new IOException(s"Unsupported $kind state version $version."))
          files   <- cursor.get[Map[String, String]]("files")
          _       <- Either.cond(
            files.valuesIterator.forall(sha256.matches),
            (),
            new IOException("Invalid SHA-256 checksum.")
          )
        yield files
        IO.fromEither(
          decoded.leftMap(error => new IOException(s"Invalid $kind state file $path (${error.getMessage})", error))
        )
      }
      .recover { case _: NoSuchFileException => Map.empty }

  def update(
      path: FS2Path,
      previous: Map[String, String],
      published: Map[String, String]
  )(publish: IO[Unit]): IO[Unit] =
    if previous == published then publish
    else
      val current = JsonObject.fromIterable(published.toList.sortBy(_._1).map { case (name, hash) =>
        name -> hash.asJson
      })
      val state = Json.obj("version" -> 1.asJson, "files" -> current.asJson)
      writeRecord(path, state.spaces2 + "\n")(publish)

  def writeRecord(path: FS2Path, contents: String)(publish: IO[Unit]): IO[Unit] =
    Files[IO].tempFile(path.parent, ".generatr-", ".tmp", None).use { staged =>
      Stream.emit(contents).through(Files[IO].writeUtf8(staged)).compile.drain *> publish *> replace(staged, path)
    }

  def fingerprint(value: String): String =
    Hashing.hashChunk(SHA256, Chunk.array(value.getBytes(UTF_8))).toString

  def checksum(path: FS2Path): IO[String] =
    Files[IO].readAll(path).through(Hashing[IO].hash(SHA256)).compile.lastOrError.map(_.toString)

  def fileMatches(path: FS2Path, expected: String): IO[Boolean] =
    Files[IO]
      .isRegularFile(path, false)
      .ifM(checksum(path).map(_ == expected), IO.pure(false))
      .recover { case _: NoSuchFileException => false }

  def replace(from: FS2Path, to: FS2Path): IO[Unit] =
    Files[IO].move(from, to, CopyFlags(AtomicMove, ReplaceExisting)).recoverWith {
      case _: AtomicMoveNotSupportedException => Files[IO].move(from, to, CopyFlags(ReplaceExisting))
    }
