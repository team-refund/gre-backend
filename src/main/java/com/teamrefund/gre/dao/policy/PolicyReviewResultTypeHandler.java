package com.teamrefund.gre.dao.policy;

import com.teamrefund.gre.entity.policy.StoredPolicyReview;
import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import org.apache.ibatis.type.BaseTypeHandler;
import org.apache.ibatis.type.JdbcType;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

public class PolicyReviewResultTypeHandler extends BaseTypeHandler<StoredPolicyReview> {
  private static final JsonMapper JSON_MAPPER = JsonMapper.builder().build();

  @Override
  public void setNonNullParameter(
      PreparedStatement statement, int index, StoredPolicyReview result, JdbcType jdbcType)
      throws SQLException {
    try {
      statement.setObject(index, JSON_MAPPER.writeValueAsString(result), Types.OTHER);
    } catch (JacksonException exception) {
      throw new SQLException("Could not serialize policy review result", exception);
    }
  }

  @Override
  public StoredPolicyReview getNullableResult(ResultSet resultSet, String columnName)
      throws SQLException {
    return readResult(resultSet.getString(columnName));
  }

  @Override
  public StoredPolicyReview getNullableResult(ResultSet resultSet, int columnIndex)
      throws SQLException {
    return readResult(resultSet.getString(columnIndex));
  }

  @Override
  public StoredPolicyReview getNullableResult(CallableStatement statement, int columnIndex)
      throws SQLException {
    return readResult(statement.getString(columnIndex));
  }

  private StoredPolicyReview readResult(String json) throws SQLException {
    if (json == null) {
      return null;
    }
    try {
      return JSON_MAPPER.readValue(json, StoredPolicyReview.class);
    } catch (JacksonException exception) {
      throw new SQLException("Could not deserialize policy review result", exception);
    }
  }
}
