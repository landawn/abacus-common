/*
 * Copyright (C) 2015 HaiYang Li
 *
 * Licensed under the Apache License, Version 2.0 (the "License"); you may not use this file except
 * in compliance with the License. You may obtain a copy of the License at
 *
 * https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express
 * or implied. See the License for the specific language governing permissions and limitations under
 * the License.
 */

package com.landawn.abacus.http;

/**
 * Enum representing standard HTTP request methods.
 *
 * <p>This enum defines the common HTTP methods used in RESTful web services
 * and HTTP communication. Each method has specific semantics defined by the
 * HTTP specification (RFC 7231 and friends).</p>
 *
 * <p>Common HTTP methods:</p>
 * <ul>
 *   <li>{@link #GET} - Retrieve a resource</li>
 *   <li>{@link #POST} - Create a new resource or submit data</li>
 *   <li>{@link #PUT} - Update or replace a resource</li>
 *   <li>{@link #DELETE} - Remove a resource</li>
 *   <li>{@link #HEAD} - Retrieve headers only (no body)</li>
 *   <li>{@link #OPTIONS} - Retrieve allowed methods for a resource</li>
 *   <li>{@link #PATCH} - Partially update a resource</li>
 *   <li>{@link #TRACE} - Echo the request for debugging</li>
 *   <li>{@link #CONNECT} - Establish a tunnel (typically for HTTPS through a proxy)</li>
 * </ul>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * HttpMethod method = HttpMethod.GET;
 * String methodName = method.name();   // "GET"
 *
 * // Using with the abacus HTTP request builders (com.landawn.abacus.http.HttpRequest):
 * String response = HttpRequest.url("http://localhost:18080/users")
 *     .jsonBody("{\"name\":\"John\"}")
 *     .post(String.class);
 * }</pre>
 *
 * <p>Note: The {@link #PATCH} and {@link #CONNECT} methods are not supported by {@link java.net.HttpURLConnection}
 * in the standard Java HTTP client implementation. See the {@link #PATCH} Javadoc for workarounds.</p>
 */
public enum HttpMethod {
    /**
     * The GET method requests a representation of the specified resource.
     * Requests using GET should only retrieve data and should have no other effect.
     */
    GET,

    /**
     * The POST method submits data to be processed to a specified resource.
     * Often used to create new resources or submit form data.
     */
    POST,

    /**
     * The PUT method replaces all current representations of the target resource with the request payload.
     * Typically used to update or create a resource at a specific URI.
     */
    PUT,

    /**
     * The DELETE method deletes the specified resource.
     */
    DELETE,

    /**
     * The HEAD method asks for a response identical to a GET request, but without the response body.
     * Useful for retrieving metadata without transferring the entire resource.
     */
    HEAD,

    /**
     * The OPTIONS method describes the communication options for the target resource.
     * Often used to determine which HTTP methods are supported by the server.
     */
    OPTIONS,

    /**
     * The TRACE method performs a message loop-back test along the path to the target resource.
     * Used for diagnostic purposes to echo back the received request.
     */
    TRACE,

    /**
     * The CONNECT method establishes a tunnel to the server identified by the target resource.
     * Typically used to create an SSL tunnel through an HTTP proxy.
     *
     * <p><b>Important Limitation:</b> like {@link #PATCH}, CONNECT cannot be issued by
     * {@link java.net.HttpURLConnection}, so {@link HttpClient} and {@link HttpRequest} reject it with an
     * {@link UnsupportedOperationException} before a connection is opened.</p>
     */
    CONNECT,

    /**
     * The PATCH method applies partial modifications to a resource.
     * Unlike PUT, PATCH is used for partial updates rather than complete replacement.
     *
     * <p><b>Important Limitation:</b> The PATCH method is not supported by {@link java.net.HttpURLConnection}
     * in the standard Java HTTP client implementation: issuing it directly on a {@code HttpURLConnection}
     * results in a {@link java.net.ProtocolException}. {@link HttpClient} and {@link HttpRequest}, which are
     * backed by {@code HttpURLConnection}, do not let it get that far - they reject PATCH with an
     * {@link UnsupportedOperationException} before a connection is opened, so it does not surface as an I/O
     * failure. {@link OkHttpRequest} and {@link com.landawn.abacus.http.v2.HttpRequest} are unaffected.</p>
     *
     * <p><b>Workarounds:</b></p>
     * <ol>
     *   <li><b>Use {@link com.landawn.abacus.http.v2.HttpRequest} or {@link OkHttpRequest}:</b> Both support PATCH natively
     *       <pre>{@code
     * String response = com.landawn.abacus.http.v2.HttpRequest.url("http://localhost:18080/users/1")
     *     .jsonBody("{\"name\":\"Updated Name\"}")
     *     .patch(String.class);
     *       }</pre>
     *   </li>
     *   <li><b>Use POST with X-HTTP-Method-Override header:</b> Some servers support method tunneling
     *       <pre>{@code
     * HttpRequest.url("http://localhost:18080/users/1")
     *     .header("X-HTTP-Method-Override", "PATCH")
     *     .post(String.class);
     *       }</pre>
     *   </li>
     *   <li><b>Use PUT for updates:</b> If the API supports it, use PUT instead
     *       <pre>{@code
     * HttpRequest.url("http://localhost:18080/users/1")
     *     .jsonBody("{\"name\":\"Updated Name\"}")
     *     .put(String.class);
     *       }</pre>
     *   </li>
     * </ol>
     *
     * <p><b>Recommendation:</b> For applications requiring PATCH support, use OkHttpClient or another
     * modern HTTP client library that fully supports all HTTP methods.</p>
     */
    PATCH
}
