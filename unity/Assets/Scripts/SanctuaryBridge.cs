using System;

namespace WiccanSanctuary
{
    /// <summary>
    /// Bridge contract between the Kotlin Android shell and the Unity 3D
    /// world. Messages are small JSON objects; see docs/bridge-contract.md.
    /// Stage 1: contract and message shapes only. Unity is embedded as a
    /// library in a later stage, so nothing here runs yet.
    /// </summary>
    public static class SanctuaryBridge
    {
        public const string MessageWorldReady = "world.ready";
        public const string MessageWorldShowPlaceholder = "world.showPlaceholder";
        public const string MessageWorldHide = "world.hide";

        /// <summary>Builds the JSON message Unity sends when the world is ready.</summary>
        public static string BuildWorldReadyMessage(string unityVersion)
        {
            if (string.IsNullOrEmpty(unityVersion))
            {
                throw new ArgumentException("unityVersion must not be empty", nameof(unityVersion));
            }

            return "{\"type\":\"" + MessageWorldReady + "\",\"unityVersion\":\""
                + EscapeJson(unityVersion) + "\"}";
        }

        /// <summary>Reads the "type" field of an incoming bridge message, or null.</summary>
        public static string ReadMessageType(string json)
        {
            if (string.IsNullOrEmpty(json))
            {
                return null;
            }

            const string marker = "\"type\":\"";
            int start = json.IndexOf(marker, StringComparison.Ordinal);
            if (start < 0)
            {
                return null;
            }

            start += marker.Length;
            int end = json.IndexOf('"', start);
            if (end < 0)
            {
                return null;
            }

            return json.Substring(start, end - start);
        }

        private static string EscapeJson(string value)
        {
            return value.Replace("\\", "\\\\").Replace("\"", "\\\"");
        }
    }
}
