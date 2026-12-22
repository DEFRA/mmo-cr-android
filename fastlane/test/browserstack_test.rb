require "minitest/autorun"
require_relative "../lib/cr_release"

class BrowserStackTest < Minitest::Test
  Client = CrRelease::BrowserStack
  UserError = FastlaneCore::Interface::FastlaneError
  ALIAS = "mmo-cr-android-dev".freeze

  def setup
    @previous = ENV.to_h.slice("BROWSERSTACK_USERNAME", "BROWSERSTACK_ACCESS_KEY")
    ENV.update("BROWSERSTACK_USERNAME" => "qa-user", "BROWSERSTACK_ACCESS_KEY" => "test-only-key")
  end

  def teardown
    %w[BROWSERSTACK_USERNAME BROWSERSTACK_ACCESS_KEY].each { |key| ENV.delete(key) }
    ENV.update(@previous)
  end

  def test_upload_sends_the_verified_file_and_alias_without_credentials_in_argv
    capture = lambda do |*argv, stdin_data:|
      assert_equal "https://api-cloud.browserstack.com/app-automate/upload", argv.last
      assert_includes argv, "file=@/release/dev.apk"
      assert_includes argv, "custom_id=#{ALIAS}"
      auth = Base64.strict_encode64("qa-user:test-only-key")
      refute_match(/qa-user|test-only-key|#{Regexp.escape(auth)}/, argv.join(" "))
      assert_includes stdin_data, auth
      [%({"app_url":"bs://123abc","custom_id":"#{ALIAS}"}\n200), Struct.new(:success?).new(true)]
    end
    assert_equal "bs://123abc", Client.upload("/release/dev.apk", custom_id: ALIAS, capture: capture).fetch("app_url")
  end

  def test_missing_credentials_fail_before_any_upload
    ENV.delete("BROWSERSTACK_ACCESS_KEY")
    error = assert_raises(UserError) { Client.upload("dev.apk", custom_id: ALIAS, capture: ->(*) { flunk }) }
    assert_match(/not configured for this Environment/, error.message)
  end

  def test_a_200_without_the_expected_alias_and_exact_id_is_not_success
    ['{"app_url":"bs://abc","custom_id":"other"}', %({"custom_id":"#{ALIAS}"}), "not json"].each do |body|
      assert_raises(UserError) { Client.upload_result(body, ALIAS) }
    end
  end

  def test_only_the_expected_manifest_identity_and_play_signer_are_accepted
    digest = "AB" * 32
    signer = "Signer #1 certificate SHA-256 digest: #{digest.downcase}\n"
    manifest = "package: name='mmo.catchrecording.dev.android' versionCode='123' versionName='2.0.0'\n"
    verify = ->(output, data) { Client.verify_identity!(output, data, package: "mmo.catchrecording.dev.android", code: 123, certificate: digest) }
    verify.call(signer, manifest)
    assert_raises(UserError) { verify.call(signer.gsub(digest.downcase, "cd" * 32), manifest) }
    assert_raises(UserError) { verify.call(signer, manifest.sub("dev", "test")) }
    assert_raises(UserError) { verify.call(signer, manifest.sub("123", "124")) }
  end
end
