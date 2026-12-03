package com.casecircuit.common.infrastructure;

import java.nio.ByteBuffer;
import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.UUID;

import org.apache.ibatis.type.BaseTypeHandler;
import org.apache.ibatis.type.JdbcType;
import org.apache.ibatis.type.MappedTypes;

@MappedTypes(UUID.class)
public class UuidBinaryTypeHandler extends BaseTypeHandler<UUID> {
    public static byte[] bytes(UUID id) {
        return ByteBuffer.allocate(16).putLong(id.getMostSignificantBits()).putLong(id.getLeastSignificantBits()).array();
    }

    private static UUID read(byte[] bytes) {
        if (bytes == null) return null;
        var buffer = ByteBuffer.wrap(bytes);
        return new UUID(buffer.getLong(), buffer.getLong());
    }

    @Override
    public void setNonNullParameter(PreparedStatement statement, int index, UUID id, JdbcType type) throws SQLException {
        statement.setBytes(index, bytes(id));
    }

    @Override
    public UUID getNullableResult(ResultSet result, String column) throws SQLException {
        return read(result.getBytes(column));
    }

    @Override
    public UUID getNullableResult(ResultSet result, int column) throws SQLException {
        return read(result.getBytes(column));
    }

    @Override
    public UUID getNullableResult(CallableStatement statement, int column) throws SQLException {
        return read(statement.getBytes(column));
    }
}
