package io.micronaut.hardwood.processor

import io.micronaut.ast.transform.test.AbstractBeanDefinitionSpec

/**
 * {@code test-suite-groovy} covers what is generated, with a version of Micronaut that compiles it.
 */
class ParquetSchemaGroovySpec extends AbstractBeanDefinitionSpec {

    void "Groovy does not compile without a version of Micronaut that compiles generated sources"() {
        when:
        buildBeanIntrospection('test.Person', '''
package test

import io.micronaut.hardwood.annotation.ParquetSchema

@ParquetSchema
class Person {
    long id
}
''')

        then:
        Throwable e = thrown()
        e.message.contains('Cannot generate the Parquet schema of [test.Person]: Groovy needs Micronaut 5.3 or later to compile generated classes')
    }
}
