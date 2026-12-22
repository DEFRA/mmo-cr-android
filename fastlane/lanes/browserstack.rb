platform :android do
  desc "Mirror the Play-signed universal APK for this release to its BrowserStack journey-test alias."
  lane :browserstack_upload do |options|
    env_key = options[:env].to_s
    env = CrRelease.environment!(env_key)
    version = CrRelease::Version.read
    CrRelease::ReleaseTag.expect_matches!(ENV["GITHUB_REF_NAME"], version)
    package = CrRelease.package_for(env_key)
    certificates = CrRelease::BrowserStack.certificates!
    custom_id = "mmo-cr-android-#{env_key}"
    publisher = CrRelease::PlayPublisher.new
    existing = options[:existing_release].to_s == "true"
    revision = CrRelease::Version.revision!(ENV["CONFIG_REVISION"], required: true)
    code = CrRelease::Version.channel_code(version.code, env.fetch(:channel), revision)
    UI.message("Mirroring #{version.tag} / #{env_key} / revision #{revision} (Play versionCode #{code})")

    FileUtils.mkdir_p(CrRelease::OUT_DIR)
    Dir.mktmpdir("browserstack-", CrRelease::OUT_DIR) do |dir|
      path = File.join(dir, "#{custom_id}-#{version.name}-#{code}.apk")
      # An existing build is already processed by Play, so a missing APK means a wrong revision: do not wait.
      publisher.download_universal_apk(package: package, version_code: code, certificates: certificates, destination: path,
                                       attempts: existing ? 1 : 6)
      CrRelease::BrowserStack.verify_apk!(path, package: package, code: code, certificates: certificates)
      result = CrRelease::BrowserStack.upload(path, custom_id: custom_id)
      CrRelease::Report.append_summary("BrowserStack ready: #{env_key}",
                                       { "Tag" => version.tag, "Package" => package, "Play track" => env.fetch(:track),
                                         "Config revision" => revision, "versionCode" => code, "APK SHA-256" => CrRelease::Report.sha256(path),
                                         "Custom ID" => custom_id, "Exact app" => result.fetch("app_url") })
    end
  end
end
