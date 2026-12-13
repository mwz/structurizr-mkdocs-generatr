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
import fs2.Stream
import fs2.io.file.Files
import fs2.io.file.Path

import java.io.IOException
import java.nio.file.NoSuchFileException

private[mkdocs] final case class RenderedPage(path: Path, title: Option[String], content: String):
  def checksum: String = GeneratedFileState.fingerprint(content)

  def write(root: Path): IO[Unit] =
    val target = root / path
    IO.println(s"Processing ${title.getOrElse("")} - $path") *>
      target.parent.traverse_(Files[IO].createDirectories) *>
      Stream.emit(content).through(Files[IO].writeUtf8(target)).compile.drain

/** Only a complete site generation can remove previously generated pages. */
private[mkdocs] object MarkdownPublication:
  private val directory = Path(".generatr-pages")
  private val markdown = Set(".md", ".markdown", ".mdown", ".mkdn", ".mkd", ".text")

  def publish(docs: Path, pages: List[RenderedPage])(finishSite: IO[Unit]): IO[Unit] =
    for
      _    <- Files[IO].createDirectories(docs)
      root <- Files[IO].realPath(docs)
      state = root / directory / "files.json"
      _        <- rejectLink(root / directory) *> rejectLink(state)
      _        <- Files[IO].createDirectories(root / directory)
      previous <- GeneratedFileState.read(state, "Markdown")
      _        <- previous.keys.toList.traverse_(validate)
      prepared <- pages.traverse(prepare(root, _))
      duplicate = prepared.groupBy(_.path).collectFirst { case (path, pages) if pages.sizeIs > 1 => path }
      _ <- duplicate.traverse_ { path =>
        IO.raiseError(new IOException(s"Multiple sections generate the same page: $path"))
      }
      current = prepared.iterator.map(page => page.path.toString -> page.checksum).toMap
      // Keep both generations until the config, assets and diagrams have succeeded.
      // A retry can then clean up pages written by either run.
      recorded = previous ++ current
      _ <- GeneratedFileState.update(state, previous, recorded)(prepared.traverse_(_.write(root)))
      _ <- finishSite
      _ <- GeneratedFileState.update(state, recorded, current)(removeObsolete(root, previous -- current.keySet))
    yield ()

  // The manifest uses string keys. Reject aliases such as "docs//guide.md" that would
  // otherwise look obsolete while resolving to the same file as a current page.
  private def validate(name: String): IO[Unit] =
    val path = Path(name)
    val invalid = name.isEmpty || path.toNioPath.getRoot != null || path.normalize.toString != name ||
      path == Path(".") || path.startsWith("..") || path.startsWith(directory)
    IO.raiseWhen(invalid)(new IOException(s"Invalid generated page path: $name"))

  private def rejectLink(path: Path): IO[Unit] =
    Files[IO]
      .isSymbolicLink(path)
      .flatMap(link => IO.raiseWhen(link)(new IOException(s"Refusing a symbolic link at $path")))

  // Resolve existing ancestors before creating any directories. An internal directory link
  // is safe to use, but record its physical path so we never follow a redirected link on cleanup.
  private def physical(path: Path): IO[Path] =
    Files[IO].realPath(path).recoverWith { case error: NoSuchFileException =>
      rejectLink(path) *> path.parent.fold(IO.raiseError[Path](error))(p => physical(p).map(_ / path.fileName))
    }

  private def prepare(root: Path, page: RenderedPage): IO[RenderedPage] =
    val target = root / page.path
    for
      _ <- validate(page.path.toString)
      _ <- Files[IO]
        .getBasicFileAttributes(target, followLinks = false)
        .flatMap { attrs =>
          IO.raiseUnless(attrs.isRegularFile)(new IOException(s"Page destination is not a regular file: $target")) *>
            Files[IO]
              .isWritable(target)
              .flatMap(writable => IO.raiseUnless(writable)(new IOException(s"Page destination is read-only: $target")))
        }
        .recover { case _: NoSuchFileException => () }
      path <- physical(target)
      _    <- IO.raiseUnless(path.startsWith(root) && path != root && !path.startsWith(root / directory))(
        new IOException(s"Page destination is outside the documentation output: $path")
      )
    yield page.copy(path = root.relativize(path))

  private def removeObsolete(root: Path, obsolete: Map[String, String]): IO[Unit] =
    obsolete.toList.traverse_ { (name, expected) =>
      val relative = Path(name)
      val path = root / relative
      IO.whenA(markdown.contains(relative.extName)) {
        // A former parent directory may now be a file or a link.
        val parents = relative.names.init.scanLeft(root)(_ / _).toList
        val checks = List(
          parents.forallM(p => Files[IO].getBasicFileAttributes(p, followLinks = false).map(_.isDirectory)),
          Files[IO].getBasicFileAttributes(path, followLinks = false).map(_.isRegularFile),
          Files[IO].realPath(path).map(_ == path),
          GeneratedFileState.checksum(path).map(_ == expected)
        )
        checks.forallM(identity).ifM(Files[IO].delete(path), IO.unit).recover { case _: NoSuchFileException => () }
      }
    }
