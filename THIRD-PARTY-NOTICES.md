# Third-party notices

CaseCircuit's own source and synthetic screenshots are covered by the [MIT License](LICENSE). The Maven Wrapper scripts are redistributed under their upstream terms. Maven and npm dependencies are declared by version, and the repository carries no dependency binaries or generated runtime distribution.

## Included Apache Maven Wrapper files

`backend/mvnw` and `backend/mvnw.cmd` match the Apache Maven Wrapper 3.3.4 `only-script` distribution, allowing for line endings. The configuration in `backend/.mvn/wrapper/maven-wrapper.properties` pins the Maven distribution used by this project. The upstream [Apache-2.0 LICENSE](backend/.mvn/wrapper/LICENSE.txt) and [NOTICE](backend/.mvn/wrapper/NOTICE.txt) accompany the scripts.

## Declared dependencies

| Dependency | Declared license in package metadata |
| --- | --- |
| Spring Boot, MyBatis-Plus, and Apache ECharts | Apache-2.0 |
| React, React DOM, React Router, Ant Design, Axios, and TanStack Query | MIT |
| MySQL Connector/J | GPL-2.0 with the Universal FOSS Exception as stated in the artifact POM |
| Liquibase Community 5.0.4 | FSL-1.1-ALv2 as stated in the artifact POM |
| Bouncy Castle 1.85 | Bouncy Castle Licence as stated in the artifact POM |

See [backend dependencies](backend/pom.xml) and the [frontend lockfile](frontend/package-lock.json) for resolved versions and transitive metadata. Check each upstream license and retain the applicable license and notice files when redistributing dependencies or binary artifacts. The screenshots show the project's UI and synthetic information. The source release contains no separately supplied font, icon, or stock-image files.
