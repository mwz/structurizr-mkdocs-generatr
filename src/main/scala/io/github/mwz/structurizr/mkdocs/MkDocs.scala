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

import java.time.ZoneId
import java.time.format.DateTimeFormatter

sealed trait SectionHierarchy
case class SectionGroup(title: Option[String], sections: Seq[SectionHierarchy]) extends SectionHierarchy
case class Section(title: Option[String], md: String, filename: String) extends SectionHierarchy

trait MkDocs:
  def writeSections(sections: Stream[IO, Section]): IO[Unit]
  def writeSectionHierarchy(sectionHierarchy: Stream[IO, SectionHierarchy]): IO[Unit]
  def writeMkDocsConfig(sections: Stream[IO, SectionHierarchy]): IO[Unit]

  /** Publish a complete site. Custom writers retain their existing additive behaviour. */
  private[mkdocs] def publishSite(sections: Seq[SectionHierarchy])(finishSite: IO[Unit]): IO[Unit] =
    writeSectionHierarchy(Stream.emits(sections)) *> finishSite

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

  private def flatten(section: SectionHierarchy): List[Section] = section match
    case SectionGroup(_, children) => children.toList.flatMap(flatten)
    case page: Section             => List(page)

  def apply(conf: PathConfig, clock: Clock[IO]): MkDocs = new MkDocs:
    private val root = conf.docsPath.fs2Path

    def writeSectionHierarchy(sectionHierarchy: Stream[IO, SectionHierarchy]): IO[Unit] =
      writeSections(sectionHierarchy.flatMap(section => Stream.emits(flatten(section))))

    private def footer: IO[String] =
      clock.realTimeInstant.map { instant =>
        val time = formatter.format(instant.atZone(ZoneId.of("UTC")))
        s"""\n
           |<div style="font-size: small; font-style: italic;">
           |$time
           |</div>""".stripMargin
      }

    private def render(section: Section, suffix: String): RenderedPage =
      RenderedPage(FS2Path(section.filename), section.title, section.md + suffix)

    def writeSections(sections: Stream[IO, Section]): IO[Unit] =
      Files[IO].createDirectories(root) *> footer.flatMap { suffix =>
        sections.evalMap(section => render(section, suffix).write(root)).compile.drain
      }

    override private[mkdocs] def publishSite(sections: Seq[SectionHierarchy])(finishSite: IO[Unit]): IO[Unit] =
      footer.flatMap { suffix =>
        val pages = sections.toList.flatMap(flatten).map(render(_, suffix))
        MarkdownPublication.publish(root, pages)(finishSite)
      }

    // Write the mkdocs config file.
    // TODO: use a default minimal config if no template is provided
    // TODO: add inline-select-svg plugin
    def writeMkDocsConfig(sections: Stream[IO, SectionHierarchy]): IO[Unit] =
      for
        nav      <- sections.compile.toList
        contents <- Files[IO].readUtf8(conf.basePath.fs2Path / "mkdocs.tmpl.yml").compile.string
        template <- IO.fromEither(parser.parse(contents))
        json = template.mapObject(_.add("docs_dir", conf.relativeDocsPath.toString.asJson).add("nav", nav.asJson))
        _ <- Stream(printer.pretty(json))
          .through(Files[IO].writeUtf8(conf.basePath.fs2Path / "mkdocs.yml", Flags.Write))
          .compile
          .drain
      yield ()
