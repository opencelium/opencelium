/*
 * // Copyright (C) <2020> <becon GmbH>
 * //
 * // This program is free software: you can redistribute it and/or modify
 * // it under the terms of the GNU General Public License as published by
 * // the Free Software Foundation, version 3 of the License.
 * //
 * // This program is distributed in the hope that it will be useful,
 * // but WITHOUT ANY WARRANTY; without even the implied warranty of
 * // MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * // GNU General Public License for more details.
 * //
 * // You should have received a copy of the GNU General Public License
 * // along with this program. If not, see <http://www.gnu.org/licenses/>.
 */

package com.becon.opencelium.backend.constant;

public interface ExceptionConstant {

    String USER_NOT_EXIST = "USER_NOT_EXIST";
    String EMAIL_ALREADY_EXIST = "EMAIL_ALREADY_EXIST";
    String EMAIL_NOT_FOUND = "EMAIL_NOT_FOUND";
    String EMAIL_NOT_EXISTS = "EMAIL_NOT_EXISTS";
    String EMAIL_RECOVERY_FAILED = "EMAIL_RECOVERY_FAILED";
    String USERNAME_ALREADY_EXIST = "USERNAME_ALREADY_EXIST";
    String USERNAME_INVALID = "USERNAME_INVALID";
    String EMAIL_OR_USERNAME_REQUIRED = "EMAIL_OR_USERNAME_REQUIRED";
    String PASSWORD_IS_NULL = "PASSWORD_IS_NULL";
    String WRONG_PASSWORD = "WRONG_PASSWORD";
    String PASSWORD_MANAGED_EXTERNALLY = "PASSWORD_MANAGED_EXTERNALLY";
    String SESSION_NOT_EXIST = "SESSION_NOT_EXIST";
    String GROUP_NOT_FOUND = "GROUP_NOT_FOUND";
    String ROLE_ALREADY_EXIST = "ROLE_ALREADY_EXIST";
    String UNSUPPORTED_HEADER_AUTH_TYPE = "UNSUPPORTED_HEADER_AUTH_TYPE";
    String MASTER_PASSWORD_REQUIRED = "MASTER_PASSWORD_REQUIRED";
    String MASTER_PASSWORD_IS_MISSING_IN_HEADER = "MASTER_PASSWORD_IS_MISSING_IN_HEADER";
    String MASTER_PASSWORD_NOT_EXIST = "MASTER_PASSWORD_NOT_EXIST";
    String MASTER_PASSWORD_WRONG = "MASTER_PASSWORD_WRONG";
    String REQUIRED_DATA_NOT_FOUND = "REQUIRED_DATA_NOT_FOUND";
    String LOG_NOT_FOUND = "LOG_NOT_FOUND";
    String INTERNAL_ERROR = "INTERNAL_ERROR";
    String INVALID_DATA = "INVALID_DATA";
    String INVALID_TOKEN = "INVALID_TOKEN";
    String TOO_MANY_ATTEMPTS = "TOO_MANY_ATTEMPTS";

    // ----------------------------------------- Storage Controller --------------------------------------- //

    String UNSUPPORTED_EXTENSION = "UNSUPPORTED_EXTENSION";

    // ----------------------------------------- Controller ----------------------------------------------- //

    String CONNECTOR_NOT_FOUND = "CONNECTOR_NOT_FOUND";
    String CONNECTOR_ALREADY_EXISTS = "CONNECTOR_ALREADY_EXISTS";
    String DECRYPTION_FAILED = "DECRYPTION_FAILED";
    String INVOKER_NOT_FOUND = "INVOKER_NOT_FOUND";

    // ----------------------------------------- Connection ----------------------------------------------- //
    String CONNECTION_NOT_FOUND = "CONNECTION_NOT_FOUND";
    String CONCURRENT_TEST_IS_FORBIDDEN = "CONCURRENT_TEST_IS_FORBIDDEN";
    String OPERATOR_EXPRESSION_IS_EMPTY = "OPERATOR_EXPRESSION_IS_EMPTY";
    // a workflow or category title in use; also the message, which older clients match on
    String TITLE_HAS_ALREADY_TAKEN = "TITLE_HAS_ALREADY_TAKEN";

    // ----------------------------------------- Method test ----------------------------------------------- //
    String METHOD_TEST_METHOD_INVALID = "METHOD_TEST_METHOD_INVALID";
    String METHOD_TEST_WRITE_NOT_CONFIRMED = "METHOD_TEST_WRITE_NOT_CONFIRMED";
    String METHOD_TEST_STATIC_VALUES_MISSING = "METHOD_TEST_STATIC_VALUES_MISSING";
    String METHOD_TEST_REQUEST_NOT_BUILT = "METHOD_TEST_REQUEST_NOT_BUILT";
    String METHOD_TEST_WORKFLOW_AMBIGUOUS = "METHOD_TEST_WORKFLOW_AMBIGUOUS";

    // ----------------------------------------- Enhancement ----------------------------------------------- //
    String ENHANCEMENT_NOT_FOUND = "ENHANCEMENT_NOT_FOUND";

    // ----------------------------------------- Scheduler ----------------------------------------------- //
    String SCHEDULER_NOT_FOUND = "SCHEDULER_NOT_FOUND";
    String FORBIDDEN = "FORBIDDEN";
}
