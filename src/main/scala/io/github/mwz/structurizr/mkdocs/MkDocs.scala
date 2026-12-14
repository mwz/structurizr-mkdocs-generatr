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
import cats.effect.kernel.Clock
import fs2.Stream
import fs2.io.file.Files
import fs2.io.file.Flags
import fs2.io.file.Path as FS2Path
import io.circe.*
import io.circe.syntax.*
import io.circe.yaml.v12.Printer
import io.circe.yaml.v12.parser

import java.io.IOException
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

sealed trait SectionHierarchy
case class SectionGroup(title: Option[String], sections: Seq[SectionHierarchy]) extends SectionHierarchy
case class Section(title: Option[String], md: String, filename: String) extends SectionHierarchy

trait MkDocs:
  def writeSections(sections: Stream[IO, Section]): IO[Unit]
  def writeSectionHierarchy(sectionHierarchy: Stream[IO, SectionHierarchy]): IO[Unit]
  def writeMkDocsConfig(sections: Stream[IO, SectionHierarchy]): IO[Unit]

object MkDocs:
  val printer = Printer.builder.withPreserveOrder(true).build()
  val formatter = DateTimeFormatter.ofPattern("dd/MM/yyyy @ HH:mm")

  // Custom encoder for SectionHierarchy
  given encodeSectionHierarchy: Encoder[SectionHierarchy] = new Encoder[SectionHierarchy]:
    final def apply(h: SectionHierarchy): Json = h match
      case sg: SectionGroup =>
        Json.obj(sg.title.getOrElse("untitled") -> sg.sections.asJson)
      case s: Section =>
        s.title.fold(s.filename.asJson)(title => JsonObject(title -> s.filename.asJson).asJson)

  private def flatten(sections: Stream[IO, SectionHierarchy]): Stream[IO, Section] =
    sections.flatMap {
      case SectionGroup(_, children) => flatten(Stream.emits(children))
      case s: Section                => Stream.emit(s)
    }

  // A generated page can have the same slug as another system (e.g. "Store ADR 1").
  // Check before writing either the pages or the navigation.
  private[mkdocs] def checkFilenames(sections: Stream[IO, SectionHierarchy]): IO[Unit] =
    flatten(sections).map(_.filename).compile.toList.flatMap { names =>
      names.groupBy(identity).collectFirst { case (name, paths) if paths.sizeIs > 1 => name } match
        case Some(name) => IO.raiseError(new IOException(s"Multiple sections generate the same page: $name"))
        case None       => IO.unit
    }

  def apply(conf: PathConfig, clock: Clock[IO]) = new MkDocs:
    def writeSectionHierarchy(sectionHierarchy: Stream[IO, SectionHierarchy]): IO[Unit] =
      writeSections(flatten(sectionHierarchy))

    def writeSections(sections: Stream[IO, Section]): IO[Unit] =
      val generatedAt: IO[ZonedDateTime] = clock.realTimeInstant.map(_.atZone(ZoneId.of("UTC")))
      Files[IO].exists(conf.docsPath.fs2Path).ifM(IO.unit, Files[IO].createDirectory(conf.docsPath.fs2Path)) >>
        sections
          .evalTap(section => IO.println(s"Processing ${section.title.getOrElse("")} - ${section.filename}"))
          .evalTap { s =>
            val filename = conf.docsPath.fs2Path / FS2Path(s.filename)
            IO.fromOption(filename.parent)(new RuntimeException(s"Path doesn't have a parent directory: $filename"))
              .flatMap { parent =>
                Files[IO]
                  .exists(parent)
                  .ifM(IO.unit, Files[IO].createDirectories(parent))
              }
          }
          .flatMap { section =>
            val filePath = conf.docsPath.fs2Path / FS2Path(section.filename)
            val footer = generatedAt.map { time =>
              s"""\n
              |<div style="font-size: small; font-style: italic;">
              |${formatter.format(time)}
              |</div>""".stripMargin
            }
            val content = footer.map(s => section.md + s)

            Stream
              .eval(content)
              .through(Files[IO].writeUtf8(filePath, Flags.Write))
          }
          .compile
          .drain

    // Write the mkdocs config file.
    // TODO: use a default minimal config if no template is provided
    // TODO: add inline-select-svg plugin
    def writeMkDocsConfig(sections: Stream[IO, SectionHierarchy]): IO[Unit] =
      val sectionsJson: IO[Json] =
        sections.compile.toList
          .map(_.asJson)

      def template(path: FS2Path) =
        Files[IO]
          .readAll(path / "mkdocs.tmpl.yml")
          .through(fs2.text.utf8.decode)
          .compile
          .string

      // populate the nav section
      for
        sectionsJson <- sectionsJson
        json         <-
          template(conf.basePath.fs2Path)
            .flatMap(s => IO.fromEither(parser.parse(s)))
            .flatTap(s => IO.println(s))
            .map(json =>
              json.hcursor
                .withFocus(_.mapObject(_.add("docs_dir", conf.basePath.relativize(conf.docsPath).toString.asJson)))
                .withFocus(_.mapObject(_.add("nav", Json.fromValues(sectionsJson.asArray.getOrElse(Vector.empty)))))
                .top
                .getOrElse(json)
            )
            .flatTap(s => IO.println(s))
        _ <- Stream(printer.pretty(json))
          .through(Files[IO].writeUtf8(conf.basePath.fs2Path / "mkdocs.yml", Flags.Write))
          .compile
          .drain
      yield ()
