package com.casecircuit;

import javax.sql.DataSource;

import com.casecircuit.mapping.PhaseOneMapper;
import org.apache.ibatis.session.SqlSessionFactory;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@Import(MyBatisXmlTest.EmbeddedDatabase.class)
class MyBatisXmlTest {

    @Autowired
    private PhaseOneMapper mapper;

    @Autowired
    private SqlSessionFactory sessions;

    @Test
    void loadsAnXmlStatementAndBindsParametersAgainstAnInMemoryConnection() {
        var statement = sessions.getConfiguration().getMappedStatement(PhaseOneMapper.class.getName() + ".sum");

        assertThat(statement.getResource()).contains("PhaseOneMapper.xml");
        assertThat(mapper.sum(7, 35)).isEqualTo(42);
        assertThat(mapper.sum(-5, 3)).isEqualTo(-2);
    }

    @TestConfiguration(proxyBeanMethods = false)
    @MapperScan(basePackageClasses = PhaseOneMapper.class)
    static class EmbeddedDatabase {
        @Bean
        DataSource dataSource() {
            var dataSource = new JdbcDataSource();
            dataSource.setURL("jdbc:h2:mem:casecircuit_mapper_test");
            return dataSource;
        }
    }
}
