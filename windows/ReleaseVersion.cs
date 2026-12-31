using System;
using System.Globalization;
using System.Text.RegularExpressions;

namespace LocalScribe
{
    // Restrict input to this project's tags. Do not treat unknown prereleases
    // as stable releases. Ignore build metadata added by the .NET SDK.
    public static class ReleaseVersion
    {
        private static bool Parse(string value, out Version core, out int? preview)
        {
            core = new Version(0, 0, 0);
            preview = null;
            var match = Regex.Match(value,
                @"^v?([0-9]+\.[0-9]+\.[0-9]+)(?:-preview\.([0-9]+))?(?:\+[A-Za-z0-9.-]+)?\z",
                RegexOptions.IgnoreCase | RegexOptions.CultureInvariant);
            if (!match.Success || !Version.TryParse(match.Groups[1].Value, out var version)) return false;
            core = version;
            if (match.Groups[2].Success)
            {
                if (!int.TryParse(match.Groups[2].Value, NumberStyles.None,
                    CultureInfo.InvariantCulture, out int number)) return false;
                preview = number;
            }
            return true;
        }

        public static bool Newer(string candidate, string installed)
        {
            if (!Parse(candidate, out var target, out var revision)
                || !Parse(installed, out var current, out var previous)) return false;
            if (target != current) return target > current;
            return previous.HasValue && (!revision.HasValue || revision.Value > previous.Value);
        }
    }
}
