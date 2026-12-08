# frozen_string_literal: true

require "open3"

CONVENTIONAL_SUBJECT = /\A(?<type>[a-z][a-z0-9-]*)(?:\([^()\r\n]+\))?(?<breaking>!)?: \S.*\z/i
BREAKING_FOOTER = /^BREAKING[ -]CHANGE: \S/
VERSION_TAG = /\Av(?:0|[1-9][0-9]*)\.(?:0|[1-9][0-9]*)\.(?:0|[1-9][0-9]*)\z/
VERSION_WORKFLOW = ".github/workflows/semver.yml"
BUMP_ORDER = { patch: 0, minor: 1, major: 2 }.freeze

def git(*arguments)
  output, error, status = Open3.capture3("git", *arguments)
  abort error unless status.success?
  output
end

def commits(previous_sha, current_sha)
  output = git("log", "--no-merges", "-z", "--format=%h%x00%s%x00%b", "#{previous_sha}..#{current_sha}")
  output.split("\0", -1).each_slice(3).filter_map do |sha, subject, body|
    [sha, subject, body] unless sha.empty?
  end
end

def bump_for(subject, body = "")
  footer = body.split(/\n[ \t]*\n/).last.to_s
  return :major if BREAKING_FOOTER.match?(footer)

  conventional = CONVENTIONAL_SUBJECT.match(subject)
  return :patch unless conventional
  return :major if conventional[:breaking]
  return :minor if conventional[:type].casecmp?("feat")

  :patch
end

def highest_bump(commit_messages)
  bumps = commit_messages.map { |_sha, subject, body| bump_for(subject, body) }
  bumps.max_by { |bump| BUMP_ORDER.fetch(bump) } || :patch
end

def validate_pull_request(previous_sha, current_sha, title)
  commit_messages = commits(previous_sha, current_sha)
  invalid_commits = commit_messages.reject { |_sha, subject, _body| CONVENTIONAL_SUBJECT.match?(subject) }
  unless invalid_commits.empty?
    descriptions = invalid_commits.map { |sha, subject, _body| "  #{sha} #{subject}" }
    abort "Expected Conventional Commits (type(scope): description):\n#{descriptions.join("\n")}"
  end

  abort "Use a Conventional Commit as the PR title: type(scope): description" unless CONVENTIONAL_SUBJECT.match?(title)

  required_bump = highest_bump(commit_messages)
  return if bump_for(title) == required_bump

  abort "The PR title must signal the same #{required_bump} bump as its commits for squash merges."
end

def version_tag_at(sha)
  tags = git("tag", "--points-at", sha).lines.map(&:strip).select { |tag| VERSION_TAG.match?(tag) }
  abort "Expected at most one app version tag at #{sha}: #{tags.join(', ')}" if tags.length > 1

  tags.first
end

def previous_version(previous_sha)
  tag = version_tag_at(previous_sha)
  return tag.delete_prefix("v") if tag

  if system("git", "cat-file", "-e", "#{previous_sha}:#{VERSION_WORKFLOW}", out: File::NULL, err: File::NULL)
    abort "Missing app version tag at #{previous_sha}. Rerun the workflow for that merge first."
  end

  version = File.read(File.expand_path("../../VERSION", __dir__)).strip
  abort "VERSION must contain a stable SemVer version" unless VERSION_TAG.match?("v#{version}")

  version
end

def next_version_tag(previous_sha, current_sha)
  return if version_tag_at(current_sha)

  ancestor = git("merge-base", previous_sha, current_sha).strip
  abort "The previous main commit must be an ancestor of the current commit" unless ancestor == previous_sha

  major, minor, patch = previous_version(previous_sha).split(".").map(&:to_i)
  case highest_bump(commits(previous_sha, current_sha))
  when :major then "v#{major + 1}.0.0"
  when :minor then "v#{major}.#{minor + 1}.0"
  when :patch then "v#{major}.#{minor}.#{patch + 1}"
  end
end

case ARGV
in ["validate", previous_sha, current_sha, title]
  validate_pull_request(previous_sha, current_sha, title)
in ["next-tag", previous_sha, current_sha]
  tag = next_version_tag(previous_sha, current_sha)
  puts tag if tag
else
  abort "Usage: semver.rb validate PREVIOUS_SHA CURRENT_SHA PR_TITLE or semver.rb next-tag PREVIOUS_SHA CURRENT_SHA"
end
