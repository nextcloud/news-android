package de.luhmer.owncloudnewsreader.helper;

import com.nextcloud.android.sso.exceptions.NextcloudHttpRequestFailedException;

import java.net.HttpURLConnection;

import retrofit2.HttpException;

/**
 * Detects that the News app is missing (or disabled) on the server.
 */
public final class NewsAppAvailability {

    private NewsAppAvailability() { }

    /**
     * Only meaningful for endpoints that always exist when the News app is installed (e.g. version,
     * folders or feeds). Creating a feed may legitimately result in a 404.
     *
     * @param throwable error of a request to the News API
     * @return true if the server doesn't know the News API
     */
    public static boolean isNewsAppMissing(Throwable throwable) {
        for (Throwable t = throwable; t != null; t = t.getCause()) {
            if (t instanceof NextcloudHttpRequestFailedException) { // Single Sign On
                return isMissingStatusCode(((NextcloudHttpRequestFailedException) t).getStatusCode());
            } else if (t instanceof HttpException) { // manual login
                return isMissingStatusCode(((HttpException) t).code());
            }
        }
        return false;
    }

    private static boolean isMissingStatusCode(int statusCode) {
        // Nextcloud 26 and newer respond with 404, older versions redirect to the start page
        return statusCode == HttpURLConnection.HTTP_NOT_FOUND || statusCode == HttpURLConnection.HTTP_MOVED_TEMP;
    }
}
