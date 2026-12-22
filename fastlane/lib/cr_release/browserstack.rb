require "base64"
require "open3"

module CrRelease
  module BrowserStack
    UPLOAD_URL = "https://api-cloud.browserstack.com/app-automate/upload".freeze
    BUILD_TOOLS = "36.0.0".freeze

    module_function

    # Quantum-ready hybrid signing uses several Play app-signing keys, so accept a comma-separated list.
    def certificates!
      digests = ENV["PLAY_APP_SIGNING_CERT_SHA256"].to_s.split(/[,\s]+/).reject(&:empty?).map { |value| Signing.normalise_fingerprint(value) }
      unless !digests.empty? && digests.all? { |digest| digest.match?(/\A[0-9A-F]{64}\z/) }
        CrRelease.fail!("Set PLAY_APP_SIGNING_CERT_SHA256 to the Play app-signing SHA-256 fingerprint(s), comma-separated")
      end
      digests.uniq
    end

    def verify_apk!(path, package:, code:, certificates:)
      tools = File.join(ENV.fetch("ANDROID_HOME"), "build-tools", BUILD_TOOLS)
      signer = tool_output(File.join(tools, "apksigner"), "verify", "--print-certs", path)
      manifest = tool_output(File.join(tools, "aapt2"), "dump", "badging", path)
      verify_identity!(signer, manifest, package: package, code: code, certificates: certificates)
    end

    def verify_identity!(signer, manifest, package:, code:, certificates:)
      signers = signer.scan(/^Signer\b.*certificate SHA-256 digest: ([[:xdigit:]]+)$/).flatten.map(&:upcase)
      CrRelease.fail!("APK is not signed with a configured Play app-signing certificate") if (signers & certificates).empty?
      identity = manifest.match(/^package: name='([^']+)' versionCode='(\d+)'/)
      CrRelease.fail!("APK is not #{package} versionCode #{code}") unless identity && identity.captures == [package, code.to_s]
    end

    def tool_output(tool, *args)
      output, status = Open3.capture2e(tool, *args)
      CrRelease.fail!("#{File.basename(tool)} failed to verify the Play APK (exit #{status.exitstatus})") unless status.success?
      output
    end

    def upload(path, custom_id:, capture: Open3.method(:capture2))
      user = ENV["BROWSERSTACK_USERNAME"]
      key = ENV["BROWSERSTACK_ACCESS_KEY"]
      if user.to_s.strip.empty? || key.to_s.strip.empty?
        CrRelease.fail!("BrowserStack credentials are missing (BROWSERSTACK_USER / BROWSERSTACK_KEY secrets)")
      end

      # Supply authentication on stdin, not in the process list, Fastlane output or a credentials file.
      auth = Base64.strict_encode64("#{user}:#{key}")
      response, status = capture.call("curl", "--disable", "--silent", "--fail", "--proto", "=https",
                                      "--connect-timeout", "15", "--max-time", "300", "--retry", "2", "--retry-max-time", "300",
                                      "--config", "-", "--form", "file=@#{path}", "--form-string", "custom_id=#{custom_id}",
                                      "--write-out", "\n%{http_code}", UPLOAD_URL,
                                      stdin_data: "header = \"Authorization: Basic #{auth}\"\n")
      body, _, http = response.rpartition("\n")
      CrRelease.fail!("BrowserStack upload failed (curl #{status.exitstatus}, HTTP #{http.to_i})") unless status.success? && http == "200"
      upload_result(body, custom_id)
    end

    def upload_result(body, custom_id)
      result = JSON.parse(body)
      unless result.is_a?(Hash) && result["custom_id"] == custom_id && result["app_url"].is_a?(String) &&
             result["app_url"].match?(%r{\Abs://[A-Za-z0-9_-]+\z})
        CrRelease.fail!("BrowserStack did not confirm the requested custom_id and app_url")
      end
      result.slice("app_url", "custom_id", "shareable_id")
    rescue JSON::ParserError
      CrRelease.fail!("BrowserStack did not return JSON")
    end
  end
end
