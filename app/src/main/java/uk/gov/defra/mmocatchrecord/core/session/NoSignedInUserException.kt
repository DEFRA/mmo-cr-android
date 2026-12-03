package uk.gov.defra.mmocatchrecord.core.session

/** Raised when local data is needed but no signed-in owner can be resolved; carries no identifier. */
class NoSignedInUserException : IllegalStateException("No signed-in user is available")
