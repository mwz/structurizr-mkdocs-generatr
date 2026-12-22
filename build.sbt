import sbtlicensereport.license.DepModuleInfo

ThisBuild / organization := "io.github.mwz"
ThisBuild / scalaVersion := "3.9.0"
ThisBuild / semanticdbEnabled := true

ThisBuild / versionScheme := Some("semver-spec")

// Open-source / POM metadata
ThisBuild / organizationName := "Michael Wizner"
ThisBuild / startYear := Some(2024)
ThisBuild / homepage := Some(uri("https://github.com/mwz/structurizr-mkdocs-generatr"))
ThisBuild / licenses := Seq("Apache-2.0" -> uri("https://www.apache.org/licenses/LICENSE-2.0.txt"))
ThisBuild / description :=
  "Static MkDocs site generator for C4 architecture model documentation created with Structurizr DSL"
ThisBuild / scmInfo := Some(
  ScmInfo(
    uri("https://github.com/mwz/structurizr-mkdocs-generatr"),
    "scm:git:https://github.com/mwz/structurizr-mkdocs-generatr.git",
    "scm:git:git@github.com:mwz/structurizr-mkdocs-generatr.git"
  )
)
ThisBuild / developers := List(
  Developer("mwz", "Michael Wizner", "mwz@users.noreply.github.com", uri("https://github.com/mwz"))
)
// Fixed end year keeps headerCheckAll stable; bump it (and NOTICE) yearly, then run `sbt headerCreateAll`
ThisBuild / headerEndYear := Some(2026)
ThisBuild / headerLicense := Some(
  HeaderLicense.ALv2(s"${startYear.value.get}-${headerEndYear.value.get}", "Michael Wizner and contributors")
)

// Dependency license check (`sbt licenseCheck`) over the scopes bundled into the fat jar
ThisBuild / licenseConfigurations := Set("compile", "runtime")
ThisBuild / licenseCheckExclusions := {
  // Dual-licensed CDDL 1.1 / GPLv2 with Classpath Exception, used under CDDL 1.1.
  // Pulled in transitively by structurizr-dsl -> structurizr-client.
  case DepModuleInfo("javax.activation", "javax.activation-api", _) => true
  case DepModuleInfo("javax.xml.bind", "jaxb-api", _)               => true
}

lazy val root = (project in file("."))
  .enablePlugins(AssemblyPlugin, HeaderPlugin)
  .settings(
    name := "structurizr-mkdocs-generatr",
    crossPaths := false,
    assembly / mainClass := Some("io.github.mwz.structurizr.mkdocs.Main"),
    assembly / assemblyJarName := "structurizr-mkdocs-generatr.jar",
    Compile / resourceGenerators += Def.task {
      val resourceDirectory = (Compile / resourceManaged).value / "META-INF"
      val projectDirectory = baseDirectory.value
      Seq("LICENSE", "NOTICE").map { name =>
        val destination = resourceDirectory / name
        IO.copyFile(projectDirectory / name, destination)
        destination
      }
    }.taskValue,
    Compile / packageDoc / mappings ++= {
      val projectDirectory = baseDirectory.value
      val converter = fileConverter.value
      Seq("LICENSE", "NOTICE").map { name =>
        converter.toVirtualFile((projectDirectory / name).toPath) -> s"META-INF/$name"
      }
    },
    assembly / assemblyMergeStrategy := {
      // sbt-scoverage writes reports and measurements into the class directory on sbt 2.
      case PathList("coverage-report" | "scoverage-data" | "scoverage-report", _*) =>
        MergeStrategy.discard
      case PathList(ps @ _*) if Assembly.isReadme(ps.last) || Assembly.isLicenseFile(ps.last) =>
        MergeStrategy.rename
      case x
          if x.endsWith("plugin.properties") || x.endsWith("module-info.class") ||
            x.endsWith("plugin.xml") =>
        MergeStrategy.discard
      case PathList("META-INF", xs @ _*) =>
        xs.map(_.toLowerCase) match {
          case ("manifest.mf" :: Nil) | ("index.list" :: Nil) | ("dependencies" :: Nil) | ("plugin.xml" :: Nil) |
              ("eclipse_.sf" :: Nil) | ("eclipse_.rsa" :: Nil) =>
            MergeStrategy.discard
          case ps @ (x :: xs) if ps.last.contains("module-info.class") =>
            MergeStrategy.discard
          case "services" :: xs =>
            MergeStrategy.filterDistinctLines
          case _ =>
            MergeStrategy.deduplicate
        }
      case x =>
        val oldStrategy = (ThisBuild / assemblyMergeStrategy).value
        oldStrategy(x)
    },
    // A fresh coverage runtime records measurements again after clean on a reused sbt server.
    Test / fork := coverageEnabled.value,
    Compile / run / fork := true,
    // assembly needs the class directories on its runtime classpath to avoid a cycle through packageBin.
    exportJars := false,
    Compile / packageBin := assembly.value,
    javacOptions ++= Seq("-source", "21", "-target", "21"),
    libraryDependencies ++= Seq(
      "com.github.alexarchambault" %% "case-app"           % "2.2.0",
      "com.github.alexarchambault" %% "case-app-cats"      % "2.2.0",
      "io.circe"                   %% "circe-core"         % "0.14.17",
      "io.circe"                   %% "circe-parser"       % "0.14.17",
      "io.circe"                   %% "circe-yaml-v12"     % "0.16.1",
      "org.typelevel"              %% "mouse"              % "1.4.0",
      "org.typelevel"              %% "toolkit"            % "0.2.0",
      "org.gnieh"                  %% "fs2-data-xml-scala" % "1.15.0",
      "com.vladsch.flexmark"        % "flexmark"           % "0.64.8",
      "com.structurizr"             % "structurizr-core"   % "6.2.4",
      ("com.structurizr"            % "structurizr-dsl"    % "6.2.4").exclude("com.google.guava" % "guava"),
      "com.structurizr"             % "structurizr-export" % "6.2.4",
      ("net.sourceforge.plantuml"   % "plantuml-mit"       % "1.2026.10").exclude("com.google.guava" % "guava"),
      // The MIT distribution omits the ELK runtime.
      "org.eclipse.elk"     % "org.eclipse.elk.core"        % "0.12.2" % Runtime,
      "org.eclipse.elk"     % "org.eclipse.elk.alg.layered" % "0.12.2" % Runtime,
      "org.eclipse.elk"     % "org.eclipse.elk.alg.mrtree"  % "0.12.2" % Runtime,
      "org.eclipse.xtext"   % "org.eclipse.xtext.xbase.lib" % "2.45.0" % Runtime,
      "org.codehaus.groovy" % "groovy-jsr223"               % "3.0.25" % Runtime,
      "org.typelevel"      %% "toolkit-test"                % "0.2.0"  % Test,
      "org.typelevel"      %% "munit-cats-effect"           % "2.2.1"  % Test
    )
  )
